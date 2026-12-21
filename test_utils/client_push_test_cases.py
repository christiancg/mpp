import base64
import json
import os
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ElementTree

import base_utils as bu
from base_utils import Conn, check, check_status, section

PROJECT = "client_push"
PLAIN_PROJECT = "client_push_plain"
INDEXES_PROJECT = "client_push_indexes"
PUSHER = "client_pusher"
PUSHER_PASSWORD = "client_pusher_pass1"
CLIENT_TIMEOUT_S = 300

MIRROR = {
    "shared/fmt.js": ("import { label } from \"shared/tags\";\n"
                      "export function money(n) { return label + n.toFixed(2); }\n"),
    "shared/tags.js": "export const label = \"EUR \";\n",
    "procedures/lib.js": "export const rate = 0.9;\n",
    "procedures/pricing.js": ("import { rate } from \"procedures/lib\";\nimport { money } from \"shared/fmt\";\n"
                              "export function quote(n) { return n * rate; }\n"
                              "export function shown(n) { return money(quote(n)); }\n"),
    "procedures/handler.js": ("import { quote } from \"procedures/pricing\";\n"
                              "return { status: 200, body: quote(10) };\n"),
    "procedures/audit.js": "return null;\n",
    "entrypoints/get-quote.json": json.dumps({"method": "GET", "path": "/quote", "procedureName": "handler"}),
    "entrypoints/quote-live.json": json.dumps({"method": "GET", "path": "/quote/live", "procedureName": "audit",
                                               "live": True}),
    "schedules/nightly.json": json.dumps({"name": "nightly", "procedureName": "audit", "cron": "0 3 * * *",
                                          "enabled": False}),
    "collections/orders/schema.json": json.dumps({"type": "object", "properties": {"total": {"type": "number"}}}),
    "collections/orders/triggers/audit.json": json.dumps({"procedureName": "audit", "events": ["CREATED"]}),
    "files/site/index.html": "<h1>shop</h1>",
    "files/site/css/app.css": "body { color: red }",
    "data/places/home.json": json.dumps({"name": "home", "where": "#geo(40.4,-3.7)"}),
}

PASSING_TEST = """import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { quote, shown } from "procedures/pricing";
describe("pricing", () => {
  it("applies the rate", () => {
    assert.equal(quote(100), 90);
  });
  it("formats through the shared module", () => {
    assert.equal(shown(100), "EUR 90.00");
  });
});
"""

FAILING_TEST = """import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { quote } from "procedures/pricing";
describe("rounding", () => {
  it("is wrong on purpose", () => {
    console.log("about to compare");
    assert.equal(quote(100), 95);
  });
  it("still passes", () => {
    assert.ok(true);
  });
});
"""

BROKEN_TEST = "import { it } from \"node:test\";\nit(\"never parses\", () => {\n"


def _write(root: str, files: dict):
    for relative, content in files.items():
        path = os.path.join(root, *relative.split("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as fp:
            fp.write(content)


def _run(cwd: str, port: int, *args, user: str = "admin", password: str = bu.PASSWORD, env_extra=None):
    env = dict(os.environ)
    env.pop("GITHUB_ACTIONS", None)
    env.update(env_extra or {})
    command = ["java", "-jar", bu.JAR_PATH, *args, "--port", str(port), "--user", user, "--password", password]
    return subprocess.run(command, check=False, capture_output=True, cwd=cwd, timeout=CLIENT_TIMEOUT_S, env=env)


def _names(reply: dict, field: str) -> set:
    return {entry.get("name") for entry in reply.get(field) or []}


def _versions(conn: Conn) -> dict:
    procedures = conn.send({"type": "LIST_PROCEDURES", "projectName": PROJECT, "includeSource": False})
    return {entry.get("name"): entry.get("version") for entry in procedures.get("procedures") or []}


def _read_file(conn: Conn, path: str):
    reply = conn.send({"type": "READ_FILE", "projectName": PROJECT, "path": path, "offset": 0, "length": 65536})
    return base64.b64decode(reply.get("content") or "") if reply.get("status") == "OK" else None


def _check_pushed(conn: Conn):
    procedures = conn.send({"type": "LIST_PROCEDURES", "projectName": PROJECT, "includeSource": True})
    sources = {entry.get("name"): entry.get("source") for entry in procedures.get("procedures") or []}
    check("every procedure is there with its source",
          sources == {name: MIRROR[f"procedures/{name}.js"] for name in ("lib", "pricing", "handler", "audit")},
          json.dumps(sources)[:400])
    shared = conn.send({"type": "LIST_SHARED_MODULES", "projectName": PROJECT})
    check("both shared modules are shared with the project", _names(shared, "sharedModules") >= {"fmt", "tags"},
          json.dumps(shared)[:400])
    entrypoints = conn.send({"type": "LIST_ENTRYPOINTS", "projectName": PROJECT})
    check("each entrypoint took its name from the file",
          _names(entrypoints, "entrypoints") == {"get-quote", "quote-live"}, json.dumps(entrypoints)[:300])
    live = {entry.get("name"): entry.get("live") for entry in entrypoints.get("entrypoints") or []}
    check("live came through the push", live == {"get-quote": False, "quote-live": True}, json.dumps(live))
    schedules = conn.send({"type": "LIST_SCHEDULES", "projectName": PROJECT})
    nightly = next(iter(schedules.get("schedules") or []), {})
    check("the schedule is there, disabled as written",
          nightly.get("name") == "nightly" and nightly.get("enabled") is False, json.dumps(schedules)[:300])
    schema = conn.send({"type": "GET_SCHEMA", "projectName": PROJECT, "collectionName": "orders"})
    written = json.loads(MIRROR["collections/orders/schema.json"])
    check("the schema is the file's object", schema.get("schema") == written, json.dumps(schema)[:300])
    triggers = conn.send({"type": "LIST_TRIGGERS", "projectName": PROJECT, "collectionName": "orders"})
    check("the trigger is on its collection", _names(triggers, "triggers") == {"audit"}, json.dumps(triggers)[:300])
    check("the files arrived byte for byte",
          _read_file(conn, "/site/index.html") == b"<h1>shop</h1>"
          and _read_file(conn, "/site/css/app.css") == b"body { color: red }", "")
    home = conn.send({"type": "FIND_BY_ID", "projectName": PROJECT, "collectionName": "places", "_id": "home"})
    where = (home.get("object") or {}).get("where")
    check("the document took its _id from the file and kept its geo value", str(where).startswith("#geo(40.4"),
          json.dumps(home)[:300])


def _push_fixture(cwd: str, port: int, mirror: str):
    section("--push deploys a mirror folder")
    _write(mirror, MIRROR)
    _write(mirror, {"tests/pricing.test.js": PASSING_TEST, ".mpp/state.json": "{}"})
    pushed = _run(cwd, port, "--push", mirror, "--project", PROJECT, "--with-shared")
    check("--push --with-shared into a new project exits 0", pushed.returncode == 0, pushed.stderr.decode())
    check("it says what it pushed", "pushed procedures/pricing.js" in pushed.stderr.decode()
          and f"pushed {len(MIRROR)} items to {PROJECT}" in pushed.stderr.decode(), pushed.stderr.decode())
    check("tests/ and .mpp/ are never pushed", "tests/" not in pushed.stderr.decode()
          and ".mpp" not in pushed.stderr.decode(), pushed.stderr.decode())
    with Conn.authenticated(port=port) as conn:
        _check_pushed(conn)
        before = _versions(conn)
        again = _run(cwd, port, "--push", mirror, "--project", PROJECT, "--with-shared")
        check("a second push exits 0", again.returncode == 0, again.stderr.decode())
        after = _versions(conn)
        check("and only raises the versions", set(after) == set(before)
              and all(after[name] == before[name] + 1 for name in before), f"{before} -> {after}")
        _check_pushed(conn)


def _push_without_shared(cwd: str, port: int):
    section("--push without --with-shared skips shared/, and a non-admin can't push shared modules")
    mirror = tempfile.mkdtemp(prefix="mpp-push-plain-")
    try:
        _write(mirror, {"shared/solo.js": "export const solo = 1;\n", "procedures/plain.js": "return 1;\n"})
        pushed = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT)
        check("--push without --with-shared exits 0", pushed.returncode == 0, pushed.stderr.decode())
        check("and says it skipped the shared module", "skipped 1 shared modules" in pushed.stderr.decode(),
              pushed.stderr.decode())
        with Conn.authenticated(port=port) as conn:
            listed = conn.send({"type": "LIST_SHARED_MODULES"})
            check("the shared module was not saved", "solo" not in _names(listed, "sharedModules"),
                  json.dumps(listed)[:300])
            check_status(f"create {PUSHER}", conn.send({
                "type": "CREATE_USER", "username": PUSHER, "password": PUSHER_PASSWORD, "admin": False,
                "globalPermissions": [], "projectPermissions": {PLAIN_PROJECT: "READ_WRITE"},
                "collectionPermissions": {}, "scriptPermissions": {PLAIN_PROJECT: "MANAGE"}}), "OK")
        as_user = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT, "--with-shared", user=PUSHER,
                       password=PUSHER_PASSWORD)
        check("a non-admin with --with-shared stops with 403", as_user.returncode == 1
              and "push stopped at shared/solo.js: 403-1" in as_user.stderr.decode(), as_user.stderr.decode())
        plain = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT, user=PUSHER, password=PUSHER_PASSWORD)
        check("the same user pushes the rest without it", plain.returncode == 0, plain.stderr.decode())
    finally:
        shutil.rmtree(mirror, ignore_errors=True)


def _push_trigger_timeout(cwd: str, port: int):
    section("--push of a trigger with timeoutMs")
    mirror = tempfile.mkdtemp(prefix="mpp-push-timeout-")
    try:
        _write(mirror, {"procedures/notify.js": "return null;\n",
                        "collections/receipts/triggers/notify.json": json.dumps(
                            {"procedureName": "notify", "events": ["CREATED"], "timeoutMs": 15000})})
        pushed = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT)
        check("--push of a trigger with timeoutMs exits 0", pushed.returncode == 0, pushed.stderr.decode())
        with Conn.authenticated(port=port) as conn:
            listed = conn.send({"type": "LIST_TRIGGERS", "projectName": PLAIN_PROJECT, "collectionName": "receipts"})
            timeouts = {entry.get("name"): entry.get("timeoutMs") for entry in listed.get("triggers") or []}
            check("the trigger keeps its timeoutMs", timeouts == {"notify": 15000}, json.dumps(listed)[:300])
        _write(mirror, {"collections/receipts/triggers/notify.json": json.dumps(
            {"procedureName": "notify", "events": ["CREATED"], "timeoutMs": 86_400_000})})
        refused = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT)
        check("a timeoutMs above triggerMaxTimeoutMs stops the push with 400-14", refused.returncode == 1
              and "push stopped at collections/receipts/triggers/notify.json: 400-14" in refused.stderr.decode(),
              refused.stderr.decode())
    finally:
        shutil.rmtree(mirror, ignore_errors=True)


def _push_refusals(cwd: str, port: int):
    section("--push refusals name the file")
    mirror = tempfile.mkdtemp(prefix="mpp-push-bad-")
    try:
        _write(mirror, {"procedures/orphan.js": "import { x } from \"procedures/nowhere\";\nexport default x;\n"})
        missing = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT)
        check("an import found nowhere is 400-18 naming the file", missing.returncode == 1
              and "push stopped at procedures/orphan.js: 400-18" in missing.stderr.decode(), missing.stderr.decode())
        os.remove(os.path.join(mirror, "procedures", "orphan.js"))
        _write(mirror, {"entrypoints/odd.json": json.dumps({"method": "GET", "path": "/odd", "procedureName": "plain",
                                                            "colour": "red"})})
        unknown = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT)
        check("a definition with an unknown field is refused naming the file, before anything is sent",
              unknown.returncode == 1 and "nothing was pushed: entrypoints/odd.json: unknown field(s) \"colour\""
              in unknown.stderr.decode(), unknown.stderr.decode())
        _write(mirror, {"entrypoints/odd.json": json.dumps({"name": "even", "method": "GET", "path": "/odd",
                                                            "procedureName": "plain"})})
        renamed = _run(cwd, port, "--push", mirror, "--project", PLAIN_PROJECT)
        check("a name that disagrees with the file name is refused before anything is sent",
              renamed.returncode == 1 and "nothing was pushed: entrypoints/odd.json" in renamed.stderr.decode(),
              renamed.stderr.decode())
        empty = tempfile.mkdtemp(prefix="mpp-push-empty-")
        nothing = _run(cwd, port, "--push", empty, "--project", PLAIN_PROJECT)
        shutil.rmtree(empty, ignore_errors=True)
        check("a folder with no layout item is a usage error", nothing.returncode == 2, nothing.stderr.decode())
    finally:
        shutil.rmtree(mirror, ignore_errors=True)


def _indexes_of(conn: Conn, project: str, collection: str) -> set:
    stats = conn.send({"type": "GET_PROJECT_STATS"}).get("stats") or {}
    for listed in stats.get("projects") or []:
        if listed.get("name") == project:
            for coll in listed.get("collections") or []:
                if coll.get("name") == collection:
                    return set(coll.get("indexes") or [])
    return set()


def _push_indexes(cwd: str, port: int):
    section("--push creates the indexes in indexes.json and never drops one")
    mirror = tempfile.mkdtemp(prefix="mpp-push-indexes-")
    indexes = "collections/orders/indexes.json"
    try:
        _write(mirror, {indexes: json.dumps(["status", "customerId", "status"]),
                        "collections/orders/schema.json": json.dumps({"type": "object"})})
        pushed = _run(cwd, port, "--push", mirror, "--project", INDEXES_PROJECT)
        check("--push of a mirror with indexes.json exits 0", pushed.returncode == 0
              and f"pushed {indexes}" in pushed.stderr.decode(), pushed.stderr.decode())
        with Conn.authenticated(port=port) as conn:
            created = _indexes_of(conn, INDEXES_PROJECT, "orders")
            check("--push creates the indexes in indexes.json", created == {"customerId", "status"}, str(created))
            _write(mirror, {indexes: json.dumps(["status"])})
            again = _run(cwd, port, "--push", mirror, "--project", INDEXES_PROJECT)
            kept = _indexes_of(conn, INDEXES_PROJECT, "orders")
            check("--push with a field removed keeps the index", again.returncode == 0
                  and kept == {"customerId", "status"}, f"{kept} {again.stderr.decode()}")
            _write(mirror, {indexes: json.dumps(["status", {"fieldName": "tenantId,email", "unique": True}])})
            unique = _run(cwd, port, "--push", mirror, "--project", INDEXES_PROJECT)
            check("--push creates a unique compound index", unique.returncode == 0
                  and "tenantId,email" in _indexes_of(conn, INDEXES_PROJECT, "orders"), unique.stderr.decode())
            saved = [conn.send({"type": "SAVE", "projectName": INDEXES_PROJECT, "collectionName": "orders",
                                "object": {"_id": doc_id, "tenantId": "t", "email": "x"}}) for doc_id in ("a", "b")]
            check("and the server enforces it", saved[0].get("status") == "OK"
                  and saved[1].get("errorCode") == "409-26", str(saved))
            _write(mirror, {indexes: json.dumps(["status", {"fieldName": "note", "text": True}])})
            texted = _run(cwd, port, "--push", mirror, "--project", INDEXES_PROJECT)
            listed = conn.send({"type": "GET_PROJECT_STATS"}).get("stats") or {}
            text_indexes = [index for d in listed.get("projects") or [] if d.get("name") == INDEXES_PROJECT
                            for coll in d.get("collections") or [] if coll.get("name") == "orders"
                            for index in coll.get("textIndexes") or []]
            check("--push creates a text index", texted.returncode == 0 and text_indexes == ["note"]
                  and "note" not in _indexes_of(conn, INDEXES_PROJECT, "orders"),
                  f"{text_indexes} {texted.stderr.decode()}")
            _write(mirror, {indexes: json.dumps({"fields": ["total"]}), "procedures/marker.js": "return 1;\n"})
            refused = _run(cwd, port, "--push", mirror, "--project", INDEXES_PROJECT)
            check("--push refuses a non-array indexes.json before sending anything", refused.returncode == 1
                  and f"nothing was pushed: {indexes}: must be a JSON array of field names" in refused.stderr.decode(),
                  refused.stderr.decode())
            procedures = conn.send({"type": "LIST_PROCEDURES", "projectName": INDEXES_PROJECT})
            check("and the procedure next to it was not saved", "marker" not in _names(procedures, "procedures"),
                  json.dumps(procedures)[:300])
    finally:
        shutil.rmtree(mirror, ignore_errors=True)


def test_push(cwd: str, port: int, mirror: str):
    _push_indexes(cwd, port)
    _push_fixture(cwd, port, mirror)
    _push_trigger_timeout(cwd, port)
    _push_without_shared(cwd, port)
    _push_refusals(cwd, port)


def test_test_runner(cwd: str, port: int, mirror: str):
    section("--test runs test files against the pushed project")
    tests = os.path.join(mirror, "tests")
    passing = _run(cwd, port, "--test", tests, "--project", PROJECT)
    out = passing.stdout.decode()
    check("a passing file exits 0", passing.returncode == 0, out + passing.stderr.decode())
    check("and prints each test", "PASS pricing > applies the rate" in out
          and "tests 2, passed 2, failed 0" in out, out)

    _write(mirror, {"tests/rounding.test.js": FAILING_TEST})
    junit = os.path.join(mirror, "out", "junit.xml")
    failing = _run(cwd, port, "--test", tests, "--project", PROJECT, "--junit", junit,
                   env_extra={"GITHUB_ACTIONS": "true"})
    out = failing.stdout.decode()
    check("a failing file exits 1", failing.returncode == 1, out + failing.stderr.decode())
    check("it prints the failure with the diff and the test's logs", "FAIL rounding > is wrong on purpose" in out
          and "90 !== 95" in out and "| about to compare" in out, out)
    check("and a GitHub annotation", "::error file=" in out and "title=rounding > is wrong on purpose::" in out, out)
    suites = ElementTree.parse(junit).getroot()
    check("the JUnit file parses with the right counts", suites.get("tests") == "4" and suites.get("failures") == "1"
          and len(suites.findall("testsuite")) == 2, ElementTree.tostring(suites).decode()[:400])
    plain = _run(cwd, port, "--test", tests, "--project", PROJECT)
    check("without GITHUB_ACTIONS there is no annotation", "::error" not in plain.stdout.decode(),
          plain.stdout.decode())

    one = _run(cwd, port, "--test", tests, "--project", PROJECT, "--test-name-pattern", "still passes")
    out = one.stdout.decode()
    check("--test-name-pattern runs only the matching test", one.returncode == 0
          and "PASS rounding > still passes" in out and "FAIL rounding > is wrong on purpose" not in out, out)

    _write(mirror, {"tests/broken.test.js": BROKEN_TEST})
    broken = _run(cwd, port, "--test", os.path.join(tests, "broken.test.js"), "--project", PROJECT)
    check("a file with a syntax error is an ERROR and exits 1", broken.returncode == 1
          and "ERROR " in broken.stdout.decode(), broken.stdout.decode())

    empty = tempfile.mkdtemp(prefix="mpp-test-empty-")
    nothing = _run(cwd, port, "--test", empty, "--project", PROJECT)
    shutil.rmtree(empty, ignore_errors=True)
    check("an empty folder exits 1", nothing.returncode == 1, nothing.stderr.decode())


def test_push_and_test(cwd: str, port: int):
    mirror = tempfile.mkdtemp(prefix="mpp-push-mirror-")
    try:
        test_push(cwd, port, mirror)
        test_test_runner(cwd, port, mirror)
    finally:
        shutil.rmtree(mirror, ignore_errors=True)
