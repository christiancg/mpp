import json
import socket
import threading
import time

from base_utils import check, check_code, check_status, read_log, section

CAP = 8
CONFIG = "featureFlags"
SECRET = "stripeKey"
SECRET_VALUE = "sk_live_resource_suite_4242"
OBJECT_SECRET = "dbLogin"
OBJECT_SECRET_PASSWORD = "hunter2-resource-suite"
RES_RUNNER = "res_runner"
RES_MANAGER = "res_manager"
RES_PASSWORD = "password123"
MASK = f"[secret:{SECRET}]"
SERVICE = "echoPool"
SERVICE_CAP = 2
SERVICE_TURN_INSTRUCTIONS = 2000000
SERVICE_HISTORY_KINDS = "CALL_PROCEDURE,TRIGGER,SCHEDULE,SERVICE"

READER_SOURCE = (
    "import resources from 'resources';\n"
    "const flags = resources.get('" + CONFIG + "');\n"
    "const key = resources.get('" + SECRET + "');\n"
    "const login = resources.get('" + OBJECT_SECRET + "');\n"
    "export const reading = () => ({ beta: flags.beta, limit: flags.limits.daily,\n"
    "    keyMatches: key === '" + SECRET_VALUE + "', keyLength: key.length, loginIsText: typeof login === 'string',\n"
    "    user: JSON.parse(login).user, frozen: Object.isFrozen(flags) && Object.isFrozen(flags.limits) });\n"
)

EXPECTED_READING = {"beta": True, "limit": 25, "keyMatches": True, "keyLength": len(SECRET_VALUE),
                    "loginIsText": True, "user": "app", "frozen": True}


def save_resource(conn, project: str, name: str, kind: str, value=None, **extra) -> dict:
    payload: dict[str, object] = {"type": "SAVE_RESOURCE", "project": project, "name": name, "kind": kind}
    if value is not None:
        payload["value"] = value
    payload.update(extra)
    return conn.send(payload)


def delete_resource(conn, project: str, name: str) -> dict:
    return conn.send({"type": "DELETE_RESOURCE", "project": project, "name": name})


def list_resources(conn, project: str, include_values: bool = False, names=None) -> dict:
    payload: dict[str, object] = {"type": "LIST_RESOURCES", "project": project}
    if include_values:
        payload["includeValues"] = True
    if names is not None:
        payload["names"] = names
    return conn.send(payload)


def listed(response: dict) -> dict:
    return {resource.get("name"): resource for resource in (response.get("resources") or [])}


def install_reader_procedures(conn, project: str):
    check_status("a reader procedure the other surfaces import",
                 conn.save_procedure("res_reader", READER_SOURCE, project=project), "OK")


def test_configs_and_secrets_are_saved_and_listed(conn, user_conn, project: str):
    section("Resources - configs and secrets are saved, listed and never return a secret's value")
    for username, level in ((RES_RUNNER, "RUN"), (RES_MANAGER, "MANAGE")):
        conn.send({"type": "DELETE_USER", "username": username})
        check_status(f"create the {level}-level user {username}", conn.send({
            "type": "CREATE_USER", "username": username, "password": RES_PASSWORD, "admin": False,
            "projectPermissions": {project: "READ"}, "scriptPermissions": {project: level}}), "OK")

    saved = save_resource(conn, project, CONFIG, "CONFIG", {"beta": True, "limits": {"daily": 25}},
                          description="feature flags")
    check_status("save a config", saved, "OK")
    check("the first save is version 1", saved.get("version") == 1, f"got {saved}")
    check_status("save a string secret", save_resource(conn, project, SECRET, "SECRET", SECRET_VALUE), "OK")
    check_status("save an object secret", save_resource(
        conn, project, OBJECT_SECRET, "SECRET", {"user": "app", "password": OBJECT_SECRET_PASSWORD}), "OK")
    check_status("a secret update without a value keeps the sealed value",
                 save_resource(conn, project, SECRET, "SECRET", description="Stripe live key"), "OK")

    everything = list_resources(conn, project, include_values=True)
    check_status("an admin lists with includeValues", everything, "OK")
    text = json.dumps(everything)
    check("no listing ever carries a secret's value",
          SECRET_VALUE not in text and OBJECT_SECRET_PASSWORD not in text, text)
    resources = listed(everything)
    check("a config lists its value on request", resources.get(CONFIG, {}).get("value") == {
        "beta": True, "limits": {"daily": 25}}, f"got {resources.get(CONFIG)}")
    check("a secret lists hasValue and no value",
          resources.get(SECRET, {}).get("hasValue") is True and "value" not in resources.get(SECRET, {}),
          f"got {resources.get(SECRET)}")
    plain = listed(list_resources(conn, project))
    check("without includeValues a config lists no value", "value" not in plain.get(CONFIG, {}),
          f"got {plain.get(CONFIG)}")

    with user_conn(RES_RUNNER, RES_PASSWORD) as runner:
        check_status("a RUN user lists the resources", list_resources(runner, project), "OK")
        check_code("a RUN user cannot ask for values", list_resources(runner, project, include_values=True),
                   "FORBIDDEN", "403-6")
        check_status("a RUN user cannot save a resource",
                     save_resource(runner, project, "intruder", "CONFIG", 1), "FORBIDDEN")
    with user_conn(RES_MANAGER, RES_PASSWORD) as manager:
        check_status("a MANAGE user asks for values", list_resources(manager, project, include_values=True), "OK")


def test_a_procedure_reads_configs_and_secrets(conn, project: str):
    section("Resources - a procedure reads configs and secrets")
    install_reader_procedures(conn, project)
    check_status("a procedure importing the reader", conn.save_procedure(
        "res_call", "import { reading } from 'procedures/res_reader'; return reading();", project=project), "OK")
    called = conn.call("res_call", project=project)
    check("CALL_PROCEDURE reads the config and both secrets", called.get("result") == EXPECTED_READING,
          f"got {called}")
    ran = conn.send({"type": "RUN_SCRIPT", "project": project, "script": (
        "import resources from 'resources';\n"
        "const missing = (() => { try { resources.get('nope'); } catch (e) { return e.message; } })();\n"
        "return { names: resources.names(), has: resources.has('" + SECRET + "'), missing };")})
    check("RUN_SCRIPT lists names, answers has and throws for a missing name", ran.get("result") == {
        "names": [OBJECT_SECRET, CONFIG, SECRET], "has": True, "missing": "resources: no resource 'nope'"},
          f"got {ran}")


def test_a_trigger_reads_them(conn, await_doc, project: str, audit: str):
    section("Resources - a trigger reads them")
    coll = "res_triggered"
    conn.send({"type": "CREATE_COLLECTION", "project": project, "collection": coll})
    check_status("a trigger procedure", conn.save_procedure(
        "res_trigger", "import db from 'db'; import args from 'args';\n"
                       "import { reading } from 'procedures/res_reader';\n"
                       "db.save(db.name, '" + audit + "', { _id: 'res-trigger-' + args.id, ...reading() });",
        project=project), "OK")
    check_status("install the trigger",
                 conn.save_trigger("res_after", ["CREATED"], "res_trigger", coll=coll, project=project), "OK")
    check_status("save a document", conn.save_doc({"_id": "t1"}, coll=coll, project=project), "OK")
    row = await_doc(conn, "res-trigger-t1", coll=audit)
    check("the trigger read the config and both secrets", _reading_of(row) == EXPECTED_READING, f"got {row}")
    conn.send({"type": "DELETE_TRIGGER", "project": project, "collection": coll, "name": "res_after"})


def test_a_schedule_reads_them(conn, await_doc, project: str, audit: str):
    section("Resources - a schedule reads them")
    check_status("a scheduled procedure", conn.save_procedure(
        "res_scheduled", "import db from 'db';\nimport { reading } from 'procedures/res_reader';\n"
                         "db.save(db.name, '" + audit + "', { _id: 'res-schedule', ...reading() });",
        project=project), "OK")
    check_status("schedule it every second", conn.send({
        "type": "SAVE_SCHEDULE", "project": project, "name": "res_every_second", "procedureName": "res_scheduled",
        "intervalMs": 1000}), "OK")
    row = await_doc(conn, "res-schedule", coll=audit, timeout=20.0)
    check("the schedule read the config and both secrets", _reading_of(row) == EXPECTED_READING, f"got {row}")
    conn.send({"type": "DELETE_SCHEDULE", "project": project, "name": "res_every_second"})


def test_an_entrypoint_reads_them(conn, http, project: str):
    section("Resources - an entrypoint reads them")
    check_status("an entrypoint procedure", conn.save_procedure(
        "res_endpoint", "import { reading } from 'procedures/res_reader'; return reading();", project=project), "OK")
    check_status("expose it", conn.send({
        "type": "SAVE_ENTRYPOINT", "project": project, "name": "res_endpoint", "method": "GET",
        "path": "/resources/reading", "procedureName": "res_endpoint"}), "OK")
    reply = http.request("GET", f"/{project}/resources/reading")
    check("it answers 200", reply.status == 200, f"got {reply.status} {reply.body!r}")
    check("the entrypoint read the config and both secrets", reply.json() == EXPECTED_READING, f"got {reply.body!r}")
    conn.send({"type": "DELETE_ENTRYPOINT", "project": project, "name": "res_endpoint"})


def test_a_logged_secret_is_masked(conn, await_history, project: str):
    section("Resources - a logged or thrown secret is masked in the reply and the run history")
    check_status("a procedure that leaks its secret", conn.save_procedure(
        "res_leaky", "import resources from 'resources';\n"
                     "const key = resources.get('" + SECRET + "');\n"
                     "console.log('charging with ' + key);\n"
                     "const login = resources.get('" + OBJECT_SECRET + "');\n"
                     "console.log(login);\n"
                     "console.log('password ' + JSON.parse(login).password);\n"
                     "throw new Error('declined for ' + key);", project=project), "OK")
    called = conn.call("res_leaky", project=project)
    check_status("the call fails", called, "ERROR")
    reply = json.dumps(called)
    check("the reply never carries the secret", SECRET_VALUE not in reply and OBJECT_SECRET_PASSWORD not in reply,
          reply)
    check("the console line is masked", (called.get("logs") or [])[:1] == ["charging with " + MASK], f"got {called}")
    object_mask = f"[secret:{OBJECT_SECRET}]"
    check("an object secret's text and its parsed fields are masked",
          (called.get("logs") or [])[1:3] == [object_mask, "password " + object_mask], f"got {called}")
    check("the error message is masked", MASK in (called.get("message") or ""), f"got {called}")
    rows = await_history(conn, runId=called.get("runId"))
    row = json.dumps(rows[0] if rows else {})
    check("the history row has the masked error", MASK in row and SECRET_VALUE not in row, row)
    check("the history row has the masked console line", "charging with " + MASK in row, row)
    check("the history row has the masked parsed field",
          "password " + object_mask in row and OBJECT_SECRET_PASSWORD not in row, row)


def test_kind_change_delete_and_cap(conn, project: str, scratch_project: str):
    section(f"Resources - a kind never changes, deleting a missing one is 404, maxResourcesPerProject={CAP}")
    check_code("a config cannot become a secret", save_resource(conn, project, CONFIG, "SECRET", "x"), "ERROR",
               "400-58")
    check_code("deleting an unknown resource is 404-16", delete_resource(conn, project, "never_saved"),
               "NOT_FOUND", "404-16")
    check_status("delete the object secret", delete_resource(conn, project, OBJECT_SECRET), "OK")
    gone = conn.send({"type": "RUN_SCRIPT", "project": project, "script": (
        "import resources from 'resources';"
        " try { resources.get('" + OBJECT_SECRET + "'); return 'found'; } catch (e) { return e.message; }")})
    check("a deleted resource is gone for the next run",
          gone.get("result") == f"resources: no resource '{OBJECT_SECRET}'", f"got {gone}")

    conn.send({"type": "DROP_PROJECT", "project": scratch_project})
    check_status("create a scratch project", conn.send({"type": "CREATE_PROJECT", "project": scratch_project}),
                 "OK")
    for index in range(CAP):
        check_status(f"save resource {index + 1} of {CAP}",
                     save_resource(conn, scratch_project, f"cap_{index}", "CONFIG", index), "OK")
    check_code("one more than the cap is refused", save_resource(conn, scratch_project, "cap_extra", "CONFIG", 1),
               "ERROR", "400-59")
    check_status("an update under the cap still works",
                 save_resource(conn, scratch_project, "cap_0", "CONFIG", 100), "OK")
    check_status("drop the scratch project", conn.send({"type": "DROP_PROJECT", "project": scratch_project}),
                 "OK")


def _reading_of(row: dict) -> dict:
    document = row.get("document") or {}
    return {key: document.get(key) for key in EXPECTED_READING}


class EchoServer:
    def __init__(self):
        self._server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self._server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self._server.bind(("127.0.0.1", 0))
        self._server.listen(16)
        self._lock = threading.Lock()
        self._accepts = 0
        self._closes = 0
        threading.Thread(target=self._accept_loop, daemon=True).start()

    @property
    def port(self) -> int:
        return self._server.getsockname()[1]

    @property
    def accepts(self) -> int:
        with self._lock:
            return self._accepts

    @property
    def closes(self) -> int:
        with self._lock:
            return self._closes

    def close(self):
        self._server.close()

    def _accept_loop(self):
        while True:
            try:
                accepted, _ = self._server.accept()
            except OSError:
                return
            with self._lock:
                self._accepts += 1
            threading.Thread(target=self._serve, args=(accepted,), daemon=True).start()

    def _serve(self, accepted):
        with accepted:
            while True:
                try:
                    data = accepted.recv(65536)
                except OSError:
                    data = b""
                if not data:
                    break
                accepted.sendall(data)
        with self._lock:
            self._closes += 1


def service_config(echo: EchoServer) -> dict:
    return {"scriptNetEnabled": True, "scriptNetAllowlist": f"127.0.0.1:{echo.port}",
            "maxServicesPerNode": SERVICE_CAP, "serviceRestartBackoffMs": 0,
            "serviceTurnInstructionBudget": SERVICE_TURN_INSTRUCTIONS}


def echo_source(port: int, version: int) -> str:
    return (
        "import net from 'net';\n"
        "let conn;\n"
        "export async function start() { conn = await net.connect({ host: '127.0.0.1', port: " + str(port) + " }); }\n"
        "export async function echo(text) {\n"
        "    await conn.write(text);\n"
        "    const buffer = Buffer.alloc(Buffer.byteLength(text));\n"
        "    let got = 0;\n"
        "    while (got < buffer.length) {\n"
        "        const read = await conn.read(buffer.subarray(got));\n"
        "        if (read === null) { throw new Error('the echo server hung up'); }\n"
        "        got += read;\n"
        "    }\n"
        "    return buffer.toString();\n"
        "}\n"
        "export function version() { return " + str(version) + "; }\n"
        "export function spin() { for (;;) {} }\n"
        "export function stop() { conn.close(); }\n"
    )


def _await(condition, timeout: float = 15.0) -> bool:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if condition():
            return True
        time.sleep(0.1)
    return condition()


def _instance(conn, project: str, name: str = SERVICE) -> dict:
    return listed(list_resources(conn, project, names=[name])).get(name, {}).get("instance") or {}


def _run(conn, project: str, body: str) -> dict:
    return conn.send({"type": "RUN_SCRIPT", "project": project,
                      "script": "import resources from 'resources';\n" + body})


def test_a_service_keeps_its_connection_between_calls(conn, echo: EchoServer, project: str):
    section("Resources - a service keeps one connection open across calls")
    check_status("save the echo service", save_resource(
        conn, project, SERVICE, "SERVICE", source=echo_source(echo.port, 1), description="echo pool",
        options={"callTimeoutMs": 5000}), "OK")
    check("a saved service is not started until called", _instance(conn, project).get("state") == "STOPPED",
          f"got {_instance(conn, project)}")
    check_status("a procedure calling the service", conn.save_procedure(
        "res_echo", "import resources from 'resources'; import args from 'args';\n"
                    "return await resources.get('" + SERVICE + "').echo(args.text);", project=project), "OK")
    first = conn.call("res_echo", {"text": "one"}, project=project)
    second = conn.call("res_echo", {"text": "two"}, project=project)
    check("the first call echoes", first.get("result") == "one", f"got {first}")
    check("the second call echoes", second.get("result") == "two", f"got {second}")
    check("the second call reused the connection", echo.accepts == 1, f"accepts={echo.accepts}")
    instance = _instance(conn, project)
    check("LIST_RESOURCES shows the instance running", instance.get("state") == "RUNNING"
          and instance.get("pendingCallCount") == 0 and bool(instance.get("startedAt")), f"got {instance}")


def test_a_re_save_restarts_the_service(conn, echo: EchoServer, project: str):
    section("Resources - a re-saved service restarts with its new source")
    check_status("re-save the echo service", save_resource(
        conn, project, SERVICE, "SERVICE", source=echo_source(echo.port, 2)), "OK")
    check("the old instance's connection is closed", _await(lambda: echo.closes >= 1), f"closes={echo.closes}")
    ran = _run(conn, project, "return await resources.get('" + SERVICE + "').version();")
    check("the next call runs the new source", ran.get("result") == 2, f"got {ran}")
    _await(lambda: echo.accepts >= 2)
    check("the new instance opened its own connection", echo.accepts == 2, f"accepts={echo.accepts}")


def test_a_runaway_call_fails_the_instance_and_the_next_call_restarts_it(conn, echo: EchoServer, project: str):
    section("Resources - a call past its turn budget fails the instance; the next call restarts it")
    ran = _run(conn, project, "try { await resources.get('" + SERVICE + "').spin(); return 'returned'; }"
                              " catch (e) { return e.message; }")
    message = str(ran.get("result"))
    check("the caller sees the instance fail", message.startswith(
        f"resources: service '{SERVICE}' failed: ScriptLimitError"), f"got {ran}")
    instance = _instance(conn, project)
    check("LIST_RESOURCES shows it failed with its error", instance.get("state") == "FAILED"
          and str(instance.get("lastError")).startswith("ScriptLimitError"), f"got {instance}")
    called = conn.call("res_echo", {"text": "three"}, project=project)
    check("the next call restarts it", called.get("result") == "three", f"got {called}")
    check("the restarted instance reconnected", echo.accepts == 3, f"accepts={echo.accepts}")


def _lifetime_lines(log_path: str, outcome: str) -> list:
    return [line for line in read_log(log_path).splitlines()
            if f"SERVICE name={SERVICE} project=" in line and " durationMs=" in line and f" outcome={outcome}" in line]


def test_a_deleted_service_stops(conn, echo: EchoServer, history, project: str, log_path: str):
    section("Resources - a deleted service stops, and each lifetime is one SERVICE history row")
    closed_before = echo.closes
    check_status("delete the echo service", delete_resource(conn, project, SERVICE), "OK")
    check("its connection is closed", _await(lambda: echo.closes > closed_before),
          f"closes={echo.closes} before={closed_before}")
    gone = _run(conn, project, "try { resources.get('" + SERVICE + "'); return 'found'; }"
                               " catch (e) { return e.message; }")
    check("the next run no longer finds it", gone.get("result") == f"resources: no resource '{SERVICE}'",
          f"got {gone}")
    rows = _await_rows(lambda: history(conn, kind="SERVICE", name=SERVICE), 3)
    outcomes = sorted(row.get("outcome") for row in rows)
    check("three lifetimes are recorded: re-saved, failed and deleted", outcomes == ["ERROR", "OK", "OK"],
          f"got {outcomes}")
    check("each lifetime logs the outcome of its row",
          _await(lambda: len(_lifetime_lines(log_path, "OK")) == 2 and len(_lifetime_lines(log_path, "ERROR")) == 1),
          f"ok={_lifetime_lines(log_path, 'OK')} error={_lifetime_lines(log_path, 'ERROR')}")
    check("no lifetime names a procedure", all("procedureName" in row and row["procedureName"] is None for row in rows),
          f"got {rows}")
    failed = [row for row in rows if row.get("outcome") == "ERROR"]
    check("the failed lifetime carries its error", bool(failed) and failed[0].get("errorName") == "ScriptLimitError",
          f"got {failed}")


def _await_rows(fetch, at_least: int) -> list:
    rows: list = []
    deadline = time.monotonic() + 15.0
    while time.monotonic() < deadline:
        rows = fetch() or []
        if len(rows) >= at_least:
            return rows
        time.sleep(0.2)
    return rows


def test_a_project_caps_its_own_services(conn, project: str, scratch_project: str):
    section("Resources - a project's services quota refuses its next instance with 503-25, not another project's")
    conn.send({"type": "DROP_PROJECT", "project": scratch_project})
    check_status("create a scratch project with services=1 and resources=2", conn.send(
        {"type": "CREATE_PROJECT", "project": scratch_project, "quotas": {"services": 1, "resources": 2}}), "OK")
    for name in ("quotaPoolA", "quotaPoolB"):
        check_status(f"save {name}", save_resource(
            conn, scratch_project, name, "SERVICE", source="export function ping() { return '" + name + "'; }"),
                     "OK")
    check_code("a third resource is past its resources quota (400-59)",
               save_resource(conn, scratch_project, "quotaPoolC", "CONFIG", 1), "ERROR", "400-59")
    ran = _run(conn, scratch_project, "return await resources.get('quotaPoolA').ping();")
    check("the first service starts", ran.get("result") == "quotaPoolA", f"got {ran}")
    caught = _run(conn, scratch_project, "try { await resources.get('quotaPoolB').ping(); return 'started'; }"
                                         " catch (e) { return e.name + ': ' + e.message; }")
    check("the second rejects with a ProjectServiceQuotaError",
          str(caught.get("result", "")).startswith("ProjectServiceQuotaError"), f"got {caught}")
    check_status("a procedure calling it", conn.save_procedure(
        "res_project_capped", "import resources from 'resources';\n"
                              "return await resources.get('quotaPoolB').ping();", project=scratch_project), "OK")
    check_code("an uncaught project refusal answers 503-25", conn.call("res_project_capped", project=scratch_project),
               "ERROR", "503-25")
    stats = conn.send({"type": "GET_PROJECT_STATS"})["stats"]
    quotas = next(p for p in stats["projects"] if p["name"] == scratch_project)["quotas"]
    check("stats count the running instance and its reserved memory",
          quotas["services"].get("used") == 1 and quotas["serviceMemoryBytes"].get("used", 0) > 0, str(quotas))
    check_status("save a service in another project", save_resource(
        conn, project, "otherProjectPool", "SERVICE", source="export function ping() { return 'other'; }"), "OK")
    other = _run(conn, project, "return await resources.get('otherProjectPool').ping();")
    check("another project still starts its service", other.get("result") == "other", f"got {other}")
    delete_resource(conn, project, "otherProjectPool")
    raised = conn.send({"type": "SET_PROJECT_QUOTAS", "project": scratch_project, "quotas": {"services": 2}})
    check_status("raise the scratch project's services quota", raised, "OK")
    again = _run(conn, scratch_project, "return await resources.get('quotaPoolB').ping();")
    check("the second service now starts", again.get("result") == "quotaPoolB", f"got {again}")
    check_status("drop the scratch project", conn.send({"type": "DROP_PROJECT", "project": scratch_project}),
                 "OK")


def test_the_node_caps_its_services(conn, project: str):
    section(f"Resources - maxServicesPerNode={SERVICE_CAP} refuses one more instance with 503-24")
    names = [f"capPool{index}" for index in range(SERVICE_CAP + 1)]
    for name in names:
        check_status(f"save {name}", save_resource(
            conn, project, name, "SERVICE", source="export function ping() { return '" + name + "'; }"), "OK")
    for name in names[:SERVICE_CAP]:
        ran = _run(conn, project, "return await resources.get('" + name + "').ping();")
        check(f"{name} starts", ran.get("result") == name, f"got {ran}")
    check_status("a procedure calling one service too many", conn.save_procedure(
        "res_capped", "import resources from 'resources';\n"
                      "return await resources.get('" + names[-1] + "').ping();", project=project), "OK")
    check_code("an uncaught capacity refusal answers 503-24", conn.call("res_capped", project=project), "ERROR",
               "503-24")
    for name in names:
        delete_resource(conn, project, name)
