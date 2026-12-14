import base_utils as bu
from base_utils import check, check_code, check_status, section

PASSING_AND_FAILING = """import { describe, it } from "node:test";
import assert from "node:assert/strict";
describe("pricing", () => {
    it("adds", () => assert.equal(1 + 1, 2));
    it("discounts", () => {
        console.log("computing");
        assert.equal(90, 95);
    });
    it.skip("later", () => {});
});"""

RATES_PROCEDURE = """export default async function () {
    const response = await fetch("https://rates.example.com/eur");
    return (await response.json()).rate;
}"""

RATES_TEST = """import { test } from "node:test";
import assert from "node:assert/strict";
import rate from "procedures/testing_rates";
test("asks the rates service", async (t) => {
    const seen = [];
    t.mock.fetch((request) => {
        seen.push(`${request.method} ${request.url}`);
        return Response.json({ rate: 0.9 });
    });
    assert.equal(await rate(), 0.9);
    assert.deepEqual(seen, ["GET https://rates.example.com/eur"]);
});
test("an unanswered request rejects", async (t) => {
    t.mock.fetch(() => undefined);
    await assert.rejects(rate(), { message: "fetch: no double answered GET https://rates.example.com/eur" });
});"""

PING_MODULE = """import { connect } from "net";
export async function ping(host) {
    const socket = await connect({ host, port: 5432 });
    await socket.write("ping");
    const buffer = new Uint8Array(8);
    const count = await socket.read(buffer);
    socket.close();
    return new TextDecoder().decode(buffer.subarray(0, count));
}"""

PING_TEST = """import { test } from "node:test";
import assert from "node:assert/strict";
import { ping } from "shared/testing_ping";
test("pings the server", async (t) => {
    t.mock.net(async (peer, target) => {
        const buffer = new Uint8Array(8);
        const count = await peer.read(buffer);
        await peer.write(target.host === "pg.internal" ? buffer.subarray(0, count) : "wrong");
    });
    assert.equal(await ping("pg.internal"), "ping");
});"""

SELECTED = """import { describe, it } from "node:test";
describe("a", () => {
    it("one", () => {});
    it("two", () => { throw new Error("not selected"); });
});"""

PRICE_PROCEDURE = """import resources from "resources";
export default async function (sku) {
    const flags = resources.get("testingFlags");
    const rows = await resources.get("testingPricing").query("select price from items where sku = $1", [sku]);
    return flags.discount ? rows[0].price * 0.9 : rows[0].price;
}"""

PRICE_TEST = """import { test } from "node:test";
import assert from "node:assert/strict";
import price from "procedures/testing_price";
test("doubles a config and a service", async (t) => {
    const seen = [];
    t.mock.resource("testingFlags", { discount: true });
    t.mock.resource("testingPricing", { query: (sql, params) => { seen.push(params[0]); return [{ price: 100 }]; } });
    assert.equal(await price("sku-1"), 90);
    assert.deepEqual(seen, ["sku-1"]);
});"""

ECHO_SERVICE = """import net from "net";
let conn;
export async function start() { conn = await net.connect({ host: "cache.internal", port: 6379 }); }
export async function echo(text) {
    await conn.write(text);
    const buffer = new Uint8Array(64);
    const count = await conn.read(buffer);
    return new TextDecoder().decode(buffer.subarray(0, count));
}
export function stop() { conn.close(); }"""

INSTANTIATE_TEST = """import { test } from "node:test";
import assert from "node:assert/strict";
import resources from "resources";
test("runs the service's own code against a net double", async (t) => {
    t.mock.net(async (peer) => {
        const buffer = new Uint8Array(64);
        const count = await peer.read(buffer);
        await peer.write(buffer.subarray(0, count));
    });
    const service = resources.instantiate("testingEcho");
    await service.start();
    assert.equal(await service.echo("hello"), "hello");
    service.stop();
});"""

PROCEDURE_CALLING_TEST = """import { test } from "node:test";
test("inside a procedure", () => {});
return "registered";"""


def statuses(report: dict) -> dict:
    return {" > ".join(entry["path"]): entry["status"] for entry in report.get("tests", [])}


def run(conn: bu.Conn, project: str, script: str, args=None) -> dict:
    payload = {"type": "RUN_SCRIPT", "projectName": project, "script": script}
    if args is not None:
        payload["args"] = args
    return conn.send(payload)


def test_report_over_the_wire(conn: bu.Conn, project: str):
    section("Tests: a passing and a failing test file over RUN_SCRIPT")
    response = run(conn, project, PASSING_AND_FAILING)
    check_status("a test file runs as an ordinary RUN_SCRIPT", response, "OK")
    report = response.get("result") or {}
    check("the result is the report", statuses(report) == {"pricing > adds": "passed",
                                                           "pricing > discounts": "failed",
                                                           "pricing > later": "skipped"}, repr(report))
    check("the summary counts each status",
          report.get("summary", {}).get("passed") == 1 and report["summary"].get("failed") == 1
          and report["summary"].get("skipped") == 1, repr(report.get("summary")))
    failed = next((entry for entry in report.get("tests", []) if entry["status"] == "failed"), {})
    error = failed.get("error", {})
    check("the failure carries the assertion fields",
          error.get("name") == "AssertionError" and error.get("code") == "ERR_ASSERTION"
          and error.get("operator") == "strictEqual" and error.get("actual") == "90"
          and error.get("expected") == "95", repr(error))
    check("the failure's line is its registration site", failed.get("line") == 5, repr(failed))
    logs = response.get("logs") or []
    first, end = failed.get("logs", [0, 0])
    offset = report.get("logLinesEmitted", 0) - len(logs)
    check("its log range maps onto the returned logs", logs[first - offset:end - offset] == ["computing"],
          f"logs={logs!r} range={failed.get('logs')!r}")


def test_doubles(conn: bu.Conn, project: str):
    section("Tests: fetch and net doubles answer without reaching the network")
    check_status("save a procedure that calls fetch",
                 conn.send({"type": "SAVE_PROCEDURE", "projectName": project, "name": "testing_rates",
                            "script": RATES_PROCEDURE}), "OK")
    response = run(conn, project, RATES_TEST)
    check("a test answers the procedure's fetch with mock.fetch while fetch is disabled",
          statuses(response.get("result") or {}) == {"asks the rates service": "passed",
                                                     "an unanswered request rejects": "passed"}, repr(response))
    check_status("save a shared module that imports connect from net",
                 conn.send({"type": "SAVE_SHARED_MODULE", "name": "testing_ping", "script": PING_MODULE,
                            "projects": [project]}), "OK")
    response = run(conn, project, PING_TEST)
    check("a test answers the shared module's socket with mock.net while net is disabled",
          statuses(response.get("result") or {}) == {"pings the server": "passed"}, repr(response))
    conn.send({"type": "DELETE_SHARED_MODULE", "name": "testing_ping"})


def test_resource_doubles(conn: bu.Conn, project: str):
    section("Tests: mock.resource doubles resources and resources.instantiate runs a service in the test")
    check_status("save a procedure that reads a config and calls a service",
                 conn.send({"type": "SAVE_PROCEDURE", "projectName": project, "name": "testing_price",
                            "script": PRICE_PROCEDURE}), "OK")
    response = run(conn, project, PRICE_TEST)
    check("mock.resource answers a config and a service stub that neither exists",
          statuses(response.get("result") or {}) == {"doubles a config and a service": "passed"}, repr(response))
    check_status("save a service that talks over net", conn.send({
        "type": "SAVE_RESOURCE", "projectName": project, "name": "testingEcho", "kind": "service",
        "source": ECHO_SERVICE}), "OK")
    response = run(conn, project, INSTANTIATE_TEST)
    check("resources.instantiate runs the service's code with the test's net double",
          statuses(response.get("result") or {}) == {"runs the service's own code against a net double": "passed"},
          repr(response))
    called = conn.send({"type": "SAVE_PROCEDURE", "projectName": project, "name": "testing_instantiate",
                        "script": "import resources from 'resources';\n"
                                  "try { resources.instantiate('testingEcho'); return 'ran'; }"
                                  " catch (e) { return e.name + ': ' + e.message; }"})
    check_status("save a procedure that instantiates", called, "OK")
    called = conn.send({"type": "CALL_PROCEDURE", "projectName": project, "procedureName": "testing_instantiate"})
    check("resources.instantiate is refused outside a test run",
          called.get("result") == "TypeError: resources.instantiate is available only in tests", repr(called))
    conn.send({"type": "DELETE_RESOURCE", "projectName": project, "name": "testingEcho"})


def test_selection_and_scope(conn: bu.Conn, project: str):
    section("Tests: selection by name and where tests may run")
    response = run(conn, project, SELECTED, {"testNamePatterns": ["^a > one$"]})
    check("args.testNamePatterns runs only the matching test",
          statuses(response.get("result") or {}) == {"a > one": "passed"}, repr(response))
    check_status("save a procedure that registers a test",
                 conn.send({"type": "SAVE_PROCEDURE", "projectName": project, "name": "testing_inside",
                            "script": PROCEDURE_CALLING_TEST}), "OK")
    called = conn.send({"type": "CALL_PROCEDURE", "projectName": project, "procedureName": "testing_inside"})
    check("CALL_PROCEDURE refuses test()",
          called.get("status") == "ERROR" and "tests run only from RUN_SCRIPT" in (called.get("message") or ""),
          repr(called))
    response = run(conn, project, 'import { test } from "node:test";\nexport default 1;')
    check("a file that registers no test keeps its own result", response.get("result") == 1, repr(response))


def test_permissions(conn: bu.Conn, project: str, conn_class):
    section("Tests: running tests needs the script grant")
    for name, grant in (("testing_runner", {project: True}), ("testing_denied", {})):
        conn.send({"type": "DELETE_USER", "username": name})
        check_status(f"create {name}", conn.send({
            "type": "CREATE_USER", "username": name, "password": "password1234", "admin": False,
            "globalPermissions": [], "projectPermissions": {project: "READ_WRITE"}, "collectionPermissions": {},
            "scriptPermissions": grant}), "OK")
    with conn_class() as granted:
        granted.authenticate("testing_runner", "password1234")
        response = run(granted, project, SELECTED, {"testNamePatterns": ["one"]})
        check("a user with the script grant runs tests",
              statuses(response.get("result") or {}) == {"a > one": "passed"}, repr(response))
    with conn_class() as denied:
        denied.authenticate("testing_denied", "password1234")
        check_code("a user without it is forbidden", run(denied, project, SELECTED), "FORBIDDEN", "403-1")
    for name in ("testing_runner", "testing_denied"):
        conn.send({"type": "DELETE_USER", "username": name})


def test_script_testing(conn: bu.Conn, project: str, conn_class):
    test_report_over_the_wire(conn, project)
    test_doubles(conn, project)
    test_resource_doubles(conn, project)
    test_selection_and_scope(conn, project)
    test_permissions(conn, project, conn_class)
