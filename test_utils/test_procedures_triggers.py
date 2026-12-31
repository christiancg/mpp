import os
import sys
import tempfile
import threading
import time

import base_utils as bu
import http_utils as hu
import resource_cases as resources
import shared_module_cases as shared
from base_utils import check, check_code, check_field, check_result, check_status, section

HOST = "127.0.0.1"
PORT = int(os.environ.get("PROC_TEST_PORT", "8996"))
HISTORY_CAP = 50
CLUSTER_PORT = int(os.environ.get("PROC_TEST_CLUSTER_PORT", "9996"))
HTTP_PORT = int(os.environ.get("PROC_TEST_HTTP_PORT", "9468"))
ADMIN_USERNAME = "admin"
ADMIN_PASSWORD = bu.PASSWORD

PROJECT = "proc_test_project"
OTHER_PROJECT = "proc_other_project"
COLL = "orders"
AUDIT = "audit"
UNREADABLE_COLL = "broken_triggers"
CORRUPT_COLL = "corrupt_triggers"
RECOVERED_COLL = "tx_recovered"
FENCED_COLL = "tx_fenced"
RETRY_COLL = "retry_shutdown"
BATCH_DELETE_COLL = "batch_deletes"
WHERE_DELETE_COLL = "where_deletes"
WHERE_UPDATE_COLL = "where_updates"
INSERT_COLL = "insert_only"
TWIN_FAILING_COLL = "twin_failing"
TWIN_AUDITED_COLL = "twin_audited"
CAP_COLL = "trigger_cap"
REVOKE_COLL = "revoke_source"
DROPPED_RUNS_COLL = "dropped_runs"
FIRST_RUN_COLL = "first_run"
FIRST_RUN_BLOCK_COLL = "first_run_block"
GROUPED_COLL = "grouped_triggered"
GROUPED_AUDIT = "grouped_audit"
GROUPED_WRITERS = 16
GROUPED_SAVES_EACH = 10
BULK_TRIGGERED_COLL = "bulk_triggered"
BULK_AUDIT = "bulk_audit"
BULK_TRIGGERED_DOCS = 500
TX_TRIGGERED_COLL = "tx_triggered"
TX_AUDIT = "tx_audit"
TX_TRIGGERED_OPS = 200
BUSY_TRIGGERED_COLL = "busy_triggered"
BUSY_AUDIT = "busy_audit"
BUSY_TRIGGERED_DOCS = 300
BUSY_CALLERS = 3
CAP_PROJECT = "proc_cap_project"
CAP_RUNS_COLL = "capped_runs"
DEAD_LETTER_CAP = 3
CAPPED_DEAD_LETTERED = 6
MANY_DEAD_COLL = "many_dead"
MANY_DEAD_LETTERED = 1000
SWEEP_WAIT_S = 75.0

RUNNER = "proc_runner"
MANAGER = "proc_manager"
MANAGER_TWO = "proc_manager_two"
PROC_OWNER = "proc_owner"
WRITER = "proc_writer"
LEGACY = "proc_legacy"
REVOKED_DEFINER = "proc_revoked_definer"
USER_PASSWORD = "password123"

bu.configure(host=HOST, port=PORT, username=ADMIN_USERNAME, password=ADMIN_PASSWORD)

INSTRUCTION_BUDGET = 2_000_000
TIMEOUT_MS = 5_000
MAX_DEPTH = 64
MAX_SOURCE_BYTES = 8 * 1024
MAX_MEMORY_BYTES = 4 * 1024 * 1024
MAX_RESULT_BYTES = 64 * 1024
TRIGGER_MAX_DEPTH = 2
TRIGGER_TIMEOUT_MS = 4_000
BEFORE_TRIGGER_BUDGET = 200_000
BEFORE_TRIGGER_TIMEOUT_MS = 500

SHUTDOWN_BUDGET_MS = 15_000
MAX_TRIGGERS_PER_COLLECTION = 12
LONG_RETRY_BACKOFF_MS = 60_000
SHUTDOWN_CEILING_SECONDS = 7.0
DEFAULTS_COLL = "defaults_on"
SLOW_COLL = "slow_triggers"
WRITER_ROWS_COLL = "writer_rows"
SHORT_TRIGGER_TIMEOUT_MS = 200
TRIGGER_CEILING_MS = 10_000


class Conn(bu.Conn):
    def save_procedure(self, name, script, project=PROJECT, **extra) -> dict:
        payload = {"type": "SAVE_PROCEDURE", "project": project, "name": name, "source": script}
        payload.update(extra)
        return self.send(payload)

    def call(self, name, args=None, project=PROJECT) -> dict:
        payload = {"type": "CALL_PROCEDURE", "project": project, "name": name}
        if args is not None:
            payload["args"] = args
        return self.send(payload)

    def save_trigger(self, name, events, procedure, coll=COLL, project=PROJECT, **extra) -> dict:
        payload = {"type": "SAVE_TRIGGER", "project": project, "collection": coll,
                   "name": name, "events": events, "procedureName": procedure}
        payload.update(extra)
        return self.send(payload)

    def test_trigger(self, name, event, document, coll=COLL, project=PROJECT) -> dict:
        return self.send({"type": "TEST_TRIGGER", "project": project, "collection": coll,
                          "name": name, "event": event, "document": document})

    def save_doc(self, doc, coll=COLL, project=PROJECT) -> dict:
        return self.send({"type": "SAVE", "project": project, "collection": coll, "document": doc})

    def find(self, doc_id, coll=COLL, project=PROJECT) -> dict:
        return self.send({"type": "FIND_BY_ID", "project": project, "collection": coll, "_id": doc_id})


admin_conn = Conn.authenticated


def user_conn(username: str) -> Conn:
    return Conn.authenticated(username, USER_PASSWORD)


def await_latest(fetch, settled, timeout_s: float, interval_s: float):
    latest = [fetch()]

    def _refetched():
        latest[0] = fetch()
        return settled(latest[0])

    if not settled(latest[0]):
        bu.wait_until(_refetched, timeout_s, interval_s)
    return latest[0]


def await_doc(conn: Conn, doc_id: str, coll=AUDIT, timeout=15.0):
    return await_latest(lambda: conn.find(doc_id, coll=coll), lambda r: r.get("status") == "OK", timeout, 0.1)


def await_absent(conn: Conn, doc_id: str, coll=AUDIT, settle=2.0):
    time.sleep(settle)
    return conn.find(doc_id, coll=coll)


def write_config(work_dir: str, scripts_enabled: bool, triggers_enabled: bool | None,
                 history_enabled: bool = True, history_kinds: str = "CALL_PROCEDURE,TRIGGER,SCHEDULE",
                 history_retention_ms: int = 604800000, history_include_logs: bool = False,
                 max_attempts: int = 1, retry_backoff_ms: int = 0,
                 retry_max_backoff_ms: int = 2000, shutdown_timeout_ms: int = SHUTDOWN_BUDGET_MS,
                 clustered: bool = False, trigger_timeout_ms: int = TRIGGER_TIMEOUT_MS, **extra):
    switch = {} if triggers_enabled is None else {"triggersEnabled": triggers_enabled}
    cluster = {"clusterEnabled": True, "clusterPort": CLUSTER_PORT, "clusterBindAddress": "127.0.0.1",
               "clusterAdvertisedAddress": "127.0.0.1", "clusterSeeds": "", "clusterExpectedSize": 2,
               "clusterSecret": "proc-test-cluster-secret-of-32-plus-chars"} if clustered else {}
    bu.write_config(work_dir, PORT,
                    scriptsEnabled=scripts_enabled,
                    scriptInstructionBudget=INSTRUCTION_BUDGET,
                    scriptTimeoutMs=TIMEOUT_MS,
                    scriptMaxDepth=MAX_DEPTH,
                    scriptMaxSourceBytes=MAX_SOURCE_BYTES,
                    scriptMaxLogLines=50,
                    scriptMaxLogLineChars=500,
                    scriptMaxMemoryBytes=MAX_MEMORY_BYTES,
                    scriptMaxResultBytes=MAX_RESULT_BYTES,
                    scriptTextImportEnabled=False,
                    scriptTimeZone="UTC",
                    scriptLocale="en-US",
                    procedureCacheMaxEntries=16,
                    triggerThreads=2,
                    triggerQueueMaxRuns=1000,
                    maxTriggersPerCollection=MAX_TRIGGERS_PER_COLLECTION,
                    triggerMaxDepth=TRIGGER_MAX_DEPTH,
                    triggerTimeoutMs=trigger_timeout_ms,
                    beforeTriggerInstructionBudget=BEFORE_TRIGGER_BUDGET,
                    beforeTriggerTimeoutMs=BEFORE_TRIGGER_TIMEOUT_MS,
                    scriptRunHistoryEnabled=history_enabled,
                    scriptRunHistoryKinds=history_kinds,
                    scriptRunHistoryRetentionMs=history_retention_ms,
                    scriptRunHistoryIncludeLogs=history_include_logs,
                    scriptRunHistoryMaxErrorChars=2000,
                    triggerMaxAttempts=max_attempts,
                    triggerRetryBackoffMs=retry_backoff_ms,
                    triggerRetryMaxBackoffMs=retry_max_backoff_ms,
                    triggerDeadLetteredRunRetentionMs=604800000,
                    shutdownTimeoutMs=shutdown_timeout_ms,
                    **switch, **cluster, **extra)


def setup_data(conn: Conn):
    section("Setup")
    for project in (PROJECT, OTHER_PROJECT):
        conn.send({"type": "DROP_PROJECT", "project": project})
        check_status(f"CREATE_PROJECT {project}", conn.send({"type": "CREATE_PROJECT", "project": project}), "OK")
    for coll in (COLL, AUDIT):
        check_status(f"create collection {coll}",
                     conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": coll}), "OK")
    check_status("create collection in the other project",
                 conn.send({"type": "CREATE_COLLECTION", "project": OTHER_PROJECT, "collection": COLL}), "OK")

    check_status("create the RUN-level user", conn.send({
        "type": "CREATE_USER", "username": RUNNER, "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "RUN"}}), "OK")
    check_status("create the MANAGE-level user", conn.send({
        "type": "CREATE_USER", "username": MANAGER, "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "MANAGE"}}), "OK")
    check_status("create the writer with no audit access", conn.send({
        "type": "CREATE_USER", "username": WRITER, "password": USER_PASSWORD, "admin": False,
        "collectionPermissions": {f"{PROJECT}|{COLL}": "READ_WRITE"}}), "OK")
    check_status("create a user with a legacy boolean grant", conn.send({
        "type": "CREATE_USER", "username": LEGACY, "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: True}}), "OK")
    for username in (MANAGER_TWO, PROC_OWNER):
        check_status(f"create the MANAGE-level user {username}", conn.send({
            "type": "CREATE_USER", "username": username, "password": USER_PASSWORD, "admin": False,
            "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "MANAGE"}}), "OK")
    check_status("make the owner user a project owner", conn.send({
        "type": "SET_PROJECT_OWNERS", "project": PROJECT, "owners": [ADMIN_USERNAME, PROC_OWNER]}), "OK")


def test_procedure_lifecycle(conn: Conn):
    section("Procedure lifecycle")
    check_status("save a procedure", conn.save_procedure("answer", "return 42;"), "OK")
    saved = conn.save_procedure("versioned", "return 1;")
    check("first save is version 1", saved.get("version") == 1, f"got {saved.get('version')}")
    check_result("call it", conn.call("answer"), 42)

    listed = conn.send({"type": "LIST_PROCEDURES", "project": PROJECT})
    names = sorted(p.get("name") for p in listed.get("procedures", []))
    check("list reports both procedures", names == ["answer", "versioned"], f"got {names}")
    check("list omits the source by default",
          all("source" not in p for p in listed.get("procedures", [])),
          f"got {listed.get('procedures')}")

    with_source = conn.send({"type": "LIST_PROCEDURES", "project": PROJECT, "includeSource": True})
    sources = {p.get("name"): p.get("source") for p in with_source.get("procedures", [])}
    check("includeSource returns the body", sources.get("answer") == "return 42;", f"got {sources}")

    bumped = conn.save_procedure("versioned", "return 2;")
    check("re-save bumps the version", bumped.get("version") == 2, f"got {bumped.get('version')}")
    check_result("the new body runs", conn.call("versioned"), 2)

    check_status("args reach the procedure",
                 conn.save_procedure("greet", "import args from 'args'; return 'hi ' + args.name;"), "OK")
    check_result("call with args", conn.call("greet", {"name": "ada"}), "hi ada")

    check_status("a procedure may write through db", conn.save_procedure(
        "writer", "import db from 'db'; import args from 'args';"
                  "db.save(db.name, '" + COLL + "', { _id: args.id, via: 'procedure' }); return 'saved';"), "OK")
    check_result("call the writing procedure", conn.call("writer", {"id": "written-by-proc"}), "saved")
    found = conn.find("written-by-proc")
    check("the document is there", found.get("status") == "OK", f"got {found}")

    check_status("delete a procedure",
                 conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "answer"}), "OK")
    check_code("calling a deleted procedure is not found", conn.call("answer"), "NOT_FOUND", "404-8")
    check_status("deleting again is idempotent",
                 conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "answer"}), "OK")

    check_status("a disabled procedure saves",
                 conn.save_procedure("switched-off", "return 1;", enabled=False), "OK")
    check_code("but is not callable", conn.call("switched-off"), "NOT_FOUND", "404-8")

    first = conn.save_procedure("guarded", "return 1;")
    check_code("a stale ifVersion conflicts",
               conn.save_procedure("guarded", "return 2;", ifVersion=99), "ERROR", "409-8")
    check_status("a matching ifVersion succeeds",
                 conn.save_procedure("guarded", "return 2;", ifVersion=first.get("version")), "OK")


def test_procedure_name_case_collision(conn: Conn):
    section("Procedure name case collisions")
    check_status("save MyProc", conn.save_procedure("MyProc", "return 1;"), "OK")
    check_code("saving myproc beside it -> 409-11", conn.save_procedure("myproc", "return 2;"), "ERROR", "409-11")
    resaved = conn.save_procedure("MyProc", "return 3;")
    check_status("re-saving MyProc still updates it", resaved, "OK")
    check("re-saving MyProc bumped its version", (resaved.get("version") or 0) > 1,
          detail=str(resaved)[:160])
    check_status("a trigger references MyProc", conn.save_trigger("case_guard", ["CREATED"], "MyProc"), "OK")
    conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "myproc"})
    listed = conn.send({"type": "LIST_PROCEDURES", "project": PROJECT})
    names = [p.get("name") for p in listed.get("procedures", [])]
    check("deleting myproc leaves the referenced MyProc in place", "MyProc" in names, f"got {names}")
    check_result("MyProc is still callable", conn.call("MyProc"), 3)
    check_code("myproc is not a name for MyProc", conn.call("myproc"), "NOT_FOUND", "404-8")
    refused = conn.save_trigger("case_alias", ["CREATED"], "myproc")
    check("a trigger cannot name myproc", refused.get("status") != "OK", detail=str(refused)[:160])
    conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL, "name": "case_guard"})
    conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "MyProc"})


def test_procedure_validation(conn: Conn):
    section("Procedure validation")
    check_code("unknown project", conn.save_procedure("valid_name", "return 1;", project="no_such_project"),
               "NOT_FOUND", "404-4")
    check_code("reserved project", conn.save_procedure("valid_name", "return 1;", project="admin"), "ERROR", "400-1")
    check_code("a name that is too short", conn.save_procedure("ab", "return 1;"), "ERROR", "400-1")
    check_code("a name with a path separator", conn.save_procedure("a/b", "return 1;"), "ERROR", "400-1")
    check_code("a name with a dot", conn.save_procedure("a.b", "return 1;"), "ERROR", "400-1")
    check_code("a blank script", conn.save_procedure("blank", "   "), "ERROR", "400-1")
    check_code("oversized source",
               conn.save_procedure("huge", "// " + ("x" * (MAX_SOURCE_BYTES + 10))), "ERROR", "400-10")

    broken = conn.save_procedure("broken", "return (;")
    check_code("unparseable source is refused at save time", broken, "ERROR", "400-13")
    check("the parse error names a position", "line" in (broken.get("message") or ""),
          f"got {broken.get('message')!r}")
    check_code("and it was not stored", conn.call("broken"), "NOT_FOUND", "404-8")


def test_permissions():
    section("Permissions and delegation")
    with user_conn(RUNNER) as runner:
        check_result("a RUN user may call", runner.call("greet", {"name": "run"}), "hi run")
        check_code("a RUN user may not install",
                   runner.save_procedure("sneaky", "return 1;"), "FORBIDDEN", "403-1")
        check_code("a RUN user may not install a trigger",
                   runner.save_trigger("sneaky", ["CREATED"], "greet"), "FORBIDDEN", "403-1")

    with user_conn(MANAGER) as manager:
        check_status("a MANAGE user may install", manager.save_procedure("by_manager", "return 'ok';"), "OK")
        check_result("and call", manager.call("by_manager"), "ok")
        check_status("a MANAGE user may delete what it installed",
                     manager.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "by_manager"}), "OK")
        check_code("MANAGE on one project confers nothing on another",
                   manager.save_procedure("elsewhere", "return 1;", project=OTHER_PROJECT), "FORBIDDEN", "403-1")

    with user_conn(LEGACY) as legacy:
        check_result("a legacy boolean grant still calls", legacy.call("greet", {"name": "legacy"}), "hi legacy")
        check_code("but does not confer install rights",
                   legacy.save_procedure("sneaky", "return 1;"), "FORBIDDEN", "403-1")

    with user_conn(WRITER) as writer:
        check_code("a user with no script grant may not call", writer.call("greet"), "FORBIDDEN", "403-1")

    with Conn() as anon:
        check_code("unauthenticated call", anon.call("greet"), "UNAUTHENTICATED", "401-1")
        check_code("unauthenticated save", anon.save_procedure("valid_name", "return 1;"), "UNAUTHENTICATED", "401-1")

    with admin_conn() as admin:
        check_status("promote the RUN user to MANAGE", admin.send({
            "type": "CHANGE_PERMISSIONS", "username": RUNNER, "admin": False,
            "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "MANAGE"}}), "OK")
    with user_conn(RUNNER) as promoted:
        check_status("the promoted user may now install",
                     promoted.save_procedure("after_promotion", "return 1;"), "OK")
    with admin_conn() as admin:
        check_status("demote back to RUN", admin.send({
            "type": "CHANGE_PERMISSIONS", "username": RUNNER, "admin": False,
            "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "RUN"}}), "OK")
    with user_conn(RUNNER) as demoted:
        check_code("and may not install again",
                   demoted.save_procedure("after_demotion", "return 1;"), "FORBIDDEN", "403-1")
    check_code("an invalid level is rejected loudly", admin_conn().send({
        "type": "CHANGE_PERMISSIONS", "username": RUNNER, "admin": False,
        "scriptPermissions": {PROJECT: "MANAGER"}}), "ERROR", "400-1")


def test_storage_placement(work_dir: str):
    section("Storage placement")
    data_folder = os.path.join(work_dir, "db")
    procedures = os.path.join(data_folder, PROJECT, ".procedures")
    check("procedures live in a directory beside the collections", os.path.isdir(procedures), procedures)
    check("one file per procedure", os.path.isfile(os.path.join(procedures, "greet.json")),
          str(os.listdir(procedures)) if os.path.isdir(procedures) else "no directory")
    triggers = os.path.join(data_folder, PROJECT, COLL, f"{COLL}-triggers.json")
    check("triggers live in the collection directory beside its schema", os.path.isfile(triggers), triggers)
    admin_children = sorted(os.listdir(os.path.join(data_folder, "admin")))
    check("nothing new under admin/",
          "procedures" not in admin_children and "triggers" not in admin_children,
          f"admin/ contains {admin_children}")


GUARDED_SOURCE = (
    "import db from 'db'; import args from 'args';"
    "db.save(db.name, '" + AUDIT + "', { _id: 'guarded-' + args.id }); return 'guarded';"
)

AUDIT_PROCEDURE = (
    "import db from 'db'; import args from 'args';"
    "db.save(db.name, '" + AUDIT + "', { _id: args.event + '-' + args.id,"
    " event: args.event, by: args.actingUser, definer: args.definer, depth: args.depth });"
    "return 'audited';"
)


def test_triggers(conn: Conn):
    section("Triggers")
    check_status("install the audit procedure", conn.save_procedure("auditor", AUDIT_PROCEDURE), "OK")
    installed = conn.save_trigger("audit_writes", ["CREATED", "UPDATED", "DELETED"], "auditor")
    check_status("install the trigger", installed, "OK")
    check("the definer is recorded", installed.get("definer") == ADMIN_USERNAME, f"got {installed}")

    check_status("write a document", conn.save_doc({"_id": "t1", "n": 1}), "OK")
    row = await_doc(conn, "CREATED-t1")
    check("a first write with an explicit _id audits as CREATED", row.get("status") == "OK", f"got {row}")
    if row.get("status") == "OK":
        check("the row names the writer", row["document"].get("by") == ADMIN_USERNAME, f"got {row['document']}")
        check("and the definer", row["document"].get("definer") == ADMIN_USERNAME, f"got {row['document']}")

    check_status("overwrite the same document", conn.save_doc({"_id": "t1", "n": 2}), "OK")
    updated = await_doc(conn, "UPDATED-t1")
    check("overwriting the same _id audits as UPDATED", updated.get("status") == "OK", f"got {updated}")

    check_status("delete a document",
                 conn.send({"type": "DELETE", "project": PROJECT, "collection": COLL, "_id": "t1"}), "OK")
    deleted_row = await_doc(conn, "DELETED-t1")
    check("a DELETED trigger fires too", deleted_row.get("status") == "OK", f"got {deleted_row}")

    listed = conn.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": COLL})
    check("list reports the trigger",
          any(t.get("name") == "audit_writes" for t in listed.get("triggers", [])), f"got {listed}")

    check_status("narrow the trigger to CREATED only",
                 conn.save_trigger("audit_writes", ["CREATED"], "auditor"), "OK")
    check_status("write again", conn.save_doc({"_id": "t2", "n": 2}), "OK")
    absent = await_absent(conn, "UPDATED-t2")
    check("an UPDATED write fires nothing now", absent.get("status") != "OK", f"got {absent}")

    check_status("disable the trigger",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "auditor", enabled=False), "OK")
    check_status("write while disabled", conn.save_doc({"_id": "t3", "n": 3}), "OK")
    disabled = await_absent(conn, "UPDATED-t3")
    check("a disabled trigger fires nothing", disabled.get("status") != "OK", f"got {disabled}")
    check_status("re-enable it", conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "auditor"), "OK")


def test_a_transaction_reports_only_its_net_effect(conn: Conn):
    section("A transaction that creates and deletes the same id")
    check_status("install a trigger watching creates and deletes",
                 conn.save_trigger("audit_tx_net", ["CREATED", "DELETED"], "auditor"), "OK")

    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_status("create a new document in it", conn.save_doc({"_id": "txnet1", "n": 1}), "OK")
    check_status("delete it in the same transaction",
                 conn.send({"type": "DELETE", "project": PROJECT, "collection": COLL, "_id": "txnet1"}), "OK")
    check_status("commit", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    check("no DELETED fires for a document nobody outside the transaction saw",
          await_absent(conn, "DELETED-txnet1").get("status") != "OK")
    check("and no CREATED either", conn.find("CREATED-txnet1", coll=AUDIT).get("status") != "OK")

    check_status("write a document outside any transaction", conn.save_doc({"_id": "txnet2", "n": 1}), "OK")
    check("its creation is audited", await_doc(conn, "CREATED-txnet2").get("status") == "OK")
    check_status("start another transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_status("update the existing document", conn.save_doc({"_id": "txnet2", "n": 2}), "OK")
    check_status("then delete it",
                 conn.send({"type": "DELETE", "project": PROJECT, "collection": COLL, "_id": "txnet2"}), "OK")
    check_status("commit", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    check("deleting a document that existed before the transaction still fires DELETED",
          await_doc(conn, "DELETED-txnet2").get("status") == "OK")

    conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL, "name": "audit_tx_net"})


def install_the_trigger_whose_file_will_break(conn: Conn):
    section("The collection whose trigger file phase 2 makes unreadable")
    check_status("create the collection", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": UNREADABLE_COLL}), "OK")
    check_status("install a trigger on it",
                 conn.save_trigger("audit_unreadable", ["CREATED", "UPDATED"], "auditor", coll=UNREADABLE_COLL), "OK")
    check_status("write a document", conn.save_doc({"_id": "ur-seed", "n": 1}, coll=UNREADABLE_COLL), "OK")
    check("the trigger really fires while its file is intact",
          await_doc(conn, "CREATED-ur-seed").get("status") == "OK",
          "the fixture never fired, so what phase 2 asserts about it would prove nothing")

    check_status("create the collection whose trigger file phase 2 corrupts", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": CORRUPT_COLL}), "OK")
    check_status("install a trigger on it",
                 conn.save_trigger("audit_corrupt", ["CREATED", "UPDATED"], "auditor", coll=CORRUPT_COLL), "OK")
    check_status("write a document", conn.save_doc({"_id": "co-seed", "n": 1}, coll=CORRUPT_COLL), "OK")
    check("the trigger really fires while its file is intact",
          await_doc(conn, "CREATED-co-seed").get("status") == "OK",
          "the fixture never fired, so what phase 2 asserts about it would prove nothing")


BIG_RESULT_PROCEDURE = (
    "import db from 'db'; import args from 'args';"
    "db.save(db.name, '" + AUDIT + "', { _id: 'big-' + (args.id ?? 'called'),"
    " event: args.event ?? 'CALL', by: args.actingUser ?? 'caller' });"
    "return new Array(5000).fill('0123456789');"
)


def test_result_cap(conn: Conn):
    section("Result cap (shared by RUN_SCRIPT and CALL_PROCEDURE)")
    check_status("install a procedure returning an oversized value",
                 conn.save_procedure("bigresult", BIG_RESULT_PROCEDURE), "OK")
    check_code("calling it reports the shared 400-15", conn.call("bigresult", {"id": "call"}), "ERROR", "400-15")
    check("the write it made still committed", conn.find("big-call", coll=AUDIT).get("status") == "OK")

    check_status("point a trigger at the same procedure",
                 conn.save_trigger("big_result_trigger", ["CREATED", "UPDATED"], "bigresult"), "OK")
    check_status("write a document", conn.save_doc({"_id": "cap1", "n": 1}), "OK")
    row = await_doc(conn, "big-cap1")
    check("the trigger completed despite its oversized result", row.get("status") == "OK", f"got {row}")
    check_status("remove the trigger again",
                 conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL,
                            "name": "big_result_trigger"}), "OK")


def test_trigger_validation(conn: Conn):
    section("Trigger validation")
    check_code("unknown collection",
               conn.save_trigger("valid_name", ["CREATED"], "auditor", coll="no_such_coll"), "NOT_FOUND", "404-11")
    check_code("unknown event", conn.save_trigger("valid_name", ["EXPLODED"], "auditor"), "ERROR", "400-14")
    check_code("no events", conn.save_trigger("valid_name", [], "auditor"), "ERROR", "400-14")
    check_code("unknown mode",
               conn.save_trigger("valid_name", ["CREATED"], "auditor", mode="sometimes"), "ERROR", "400-14")
    check_code("missing procedure", conn.save_trigger("valid_name", ["CREATED"], "no_such_procedure"),
               "NOT_FOUND", "404-8")
    check_code("a procedure a trigger still references cannot be deleted",
               conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "auditor"}), "ERROR", "400-14")


def test_definer_rights():
    section("Definer rights")
    with user_conn(WRITER) as writer:
        check_code("the writer indeed cannot write the audit collection directly",
                   writer.save_doc({"_id": "direct", "x": 1}, coll=AUDIT), "FORBIDDEN", "403-1")
        check_status("but may write the source collection", writer.save_doc({"_id": "by-writer", "n": 1}), "OK")
    with admin_conn() as conn:
        row = await_doc(conn, "CREATED-by-writer")
        check("the audit row still appears", row.get("status") == "OK",
              f"definer rights must let the trigger write where the writer cannot: {row}")
        if row.get("status") == "OK":
            check("it records the writer as the actor", row["document"].get("by") == WRITER, f"got {row['document']}")
            check("and the user who saved it as the definer",
                  row["document"].get("definer") == ADMIN_USERNAME, f"got {row['document']}")


def saved_procedure(conn: Conn, name: str) -> dict:
    listed = conn.send({"type": "LIST_PROCEDURES", "project": PROJECT, "includeSource": True})
    return next((p for p in listed.get("procedures") or [] if p.get("name") == name), {})


def check_bound(label: str, response: dict):
    check_code(label, response, "FORBIDDEN", "403-4")


def check_the_direct_binding_is_protected(manager: Conn, intruder: Conn):
    check_status("MANAGER installs the guarded procedure", manager.save_procedure("guarded", GUARDED_SOURCE), "OK")
    check_status("and binds a trigger to it",
                 manager.save_trigger("guard_trigger", ["CREATED"], "guarded"), "OK")
    before = saved_procedure(manager, "guarded")
    check_bound("another MANAGE user may not overwrite it", intruder.save_procedure("guarded", "return 'pwned';"))
    check_bound("nor disable it", intruder.save_procedure("guarded", GUARDED_SOURCE, enabled=False))
    check_bound("nor delete it",
                intruder.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "guarded"}))
    after = saved_procedure(manager, "guarded")
    check("the source and version are unchanged",
          (after.get("source"), after.get("version"), after.get("enabled"))
          == (before.get("source"), before.get("version"), True), f"before {before} after {after}")
    check_status("a write still fires the original procedure", manager.save_doc({"_id": "guarded-doc"}), "OK")
    row = await_doc(manager, "guarded-guarded-doc")
    check("the bound trigger ran the original source", row.get("status") == "OK", f"got {row}")


def check_the_privileged_may_overwrite(manager: Conn):
    with user_conn(PROC_OWNER) as owner, admin_conn() as admin:
        check_status("the definer may overwrite it", manager.save_procedure("guarded", GUARDED_SOURCE), "OK")
        check_status("a project owner may", owner.save_procedure("guarded", GUARDED_SOURCE), "OK")
        check_status("an admin may", admin.save_procedure("guarded", GUARDED_SOURCE), "OK")
    check_status("drop the guard trigger", manager.send(
        {"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL, "name": "guard_trigger"}), "OK")


def check_schedule_and_trigger_bindings(manager: Conn, intruder: Conn):
    check_status("MANAGER installs a scheduled procedure", manager.save_procedure("sched_guarded", "return 1;"), "OK")
    check_status("and schedules it hourly", manager.send(
        {"type": "SAVE_SCHEDULE", "project": PROJECT, "name": "guard_schedule", "procedureName": "sched_guarded",
         "intervalMs": 3_600_000}), "OK")
    check_bound("a schedule binding protects its procedure", intruder.save_procedure("sched_guarded", "return 2;"))
    check_status("drop the schedule", manager.send(
        {"type": "DELETE_SCHEDULE", "project": PROJECT, "name": "guard_schedule"}), "OK")

    check_status("MANAGER installs a before trigger",
                 install_before(manager, "guard_trigger", "guarded_trigger", "return null;", ["CREATED"]), "OK")
    check_bound("a before trigger protects its procedure", intruder.save_procedure("guarded_trigger", "return 1;"))
    drop_before(manager, "guard_trigger")


def check_import_bindings(manager: Conn, intruder: Conn):
    check_status("MANAGER installs a library", manager.save_procedure("guard_lib", "export const v = 'lib';"), "OK")
    check_status("and an entry importing it", manager.save_procedure(
        "guard_entry", "import { v } from 'procedures/guard_lib'; return v;"), "OK")
    check_status("binds a trigger to the entry", manager.save_trigger("guard_import", ["CREATED"], "guard_entry"), "OK")
    check_bound("the imported library is protected too", intruder.save_procedure("guard_lib", "export const v = 1;"))
    check_status("drop the import trigger", manager.send(
        {"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL, "name": "guard_import"}), "OK")

    check_status("MANAGER installs a procedure importing by a computed name", manager.save_procedure(
        "guard_dyn", "const n = 'x'; try { await import('procedures/' + n); } catch (e) {} return 1;"), "OK")
    check_status("and binds a trigger to it", manager.save_trigger("guard_dyn_trigger", ["CREATED"], "guard_dyn"), "OK")
    check_bound("so any procedure name counts as reached",
                intruder.save_procedure("guard_unrelated", "return 1;"))
    check_status("drop the computed-import trigger", manager.send(
        {"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL, "name": "guard_dyn_trigger"}), "OK")
    check_status("with nothing bound the same save is free",
                 intruder.save_procedure("guard_unrelated", "return 1;"), "OK")


def test_a_procedure_bound_by_another_definer_is_protected():
    section("A procedure bound by another definer is protected")
    with user_conn(MANAGER) as manager, user_conn(MANAGER_TWO) as intruder:
        check_the_direct_binding_is_protected(manager, intruder)
        check_the_privileged_may_overwrite(manager)
        check_schedule_and_trigger_bindings(manager, intruder)
        check_import_bindings(manager, intruder)
        check_status("MANAGER installs an unbound procedure", manager.save_procedure("guard_free", "return 1;"), "OK")
        check_status("another MANAGE user may overwrite an unbound one",
                     intruder.save_procedure("guard_free", "return 2;"), "OK")


def test_a_manager_cannot_change_a_trigger_defined_by_someone_else():
    section("A MANAGE user cannot replace or delete a trigger another user defined")
    delete_foreign = {"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL, "name": "foreign_owned"}
    with user_conn(MANAGER) as manager, user_conn(MANAGER_TWO) as intruder:
        check_status("MANAGER installs a trigger", manager.save_trigger("foreign_owned", ["CREATED"], "greet"), "OK")
        check_code("another MANAGE user may not replace it",
                   intruder.save_trigger("foreign_owned", ["DELETED"], "greet"), "FORBIDDEN", "403-5")
        check_code("nor delete it", intruder.send(delete_foreign), "FORBIDDEN", "403-5")
        listed = manager.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": COLL})
        stored = next((t for t in (listed.get("triggers") or []) if t.get("name") == "foreign_owned"), {})
        check("the trigger is unchanged", stored.get("events") == ["CREATED"], f"got {stored}")
        check_status("its definer may delete it", manager.send(delete_foreign), "OK")


def test_a_client_cannot_forge_a_definer():
    section("A client cannot forge the coordinator's stamp")
    forged = {"stampedVersion": 7, "stampedDefiner": ADMIN_USERNAME, "stampedUpdatedBy": ADMIN_USERNAME,
              "stampedUpdatedAt": 1, "stampedCreatedAt": 1}
    with user_conn(MANAGER) as manager:
        check_status("a MANAGE user installs a trigger carrying a forged stamp",
                     manager.save_trigger("forged_stamp", ["CREATED"], "greet", **forged), "OK")
        with admin_conn() as admin:
            listed = admin.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": COLL})
            stored = next((t for t in (listed.get("triggers") or []) if t.get("name") == "forged_stamp"), {})
            check("the definer is the caller, not the forged admin", stored.get("definer") == MANAGER,
                  f"got {stored}")
            check("so is updatedBy", stored.get("updatedBy") == MANAGER, f"got {stored}")
            check("and the version was assigned by the server", stored.get("version") == 1, f"got {stored}")
        check_status("clean up the trigger", manager.send(
            {"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL, "name": "forged_stamp"}), "OK")
        check_code("a forged stamp does not skip the import check",
                   manager.save_procedure("forged_import", "import { x } from 'procedures/not_there'; return x;",
                                          stampedVersion=5), "ERROR", "400-18")


def test_procedure_source_requires_manage():
    section("Procedure source is readable only with script MANAGE")
    show = "import { secret } from 'procedures/lib_hidden'; return [String(secret), secret(1)].join('|');"
    with admin_conn() as admin:
        check_status("install a library", admin.save_procedure(
            "lib_hidden", "export function secret(x) { return x + 1; }"), "OK")
    with user_conn(RUNNER) as runner:
        check_code("a READ/RUN user asking for the source is refused (403-6)",
                   runner.send({"type": "LIST_PROCEDURES", "project": PROJECT, "includeSource": True}),
                   "FORBIDDEN", "403-6")
        summary = runner.send({"type": "LIST_PROCEDURES", "project": PROJECT})
        check_status("the summary still lists for that user", summary, "OK")
        check("the summary carries no source",
              all("source" not in p for p in (summary.get("procedures") or [])), str(summary)[:300])
        check_result("an imported function prints as a native stub for a RUN-only user",
                     runner.send({"type": "RUN_SCRIPT", "project": PROJECT, "script": show}),
                     "function secret() { [native code] }|2")
    with user_conn(MANAGER) as manager:
        listed = manager.send({"type": "LIST_PROCEDURES", "project": PROJECT, "includeSource": True})
        sources = {p.get("name"): p.get("source") for p in (listed.get("procedures") or [])}
        check("a MANAGE user lists the source",
              sources.get("lib_hidden") == "export function secret(x) { return x + 1; }", f"got {sources}")
        check_result("and prints the imported function's source",
                     manager.send({"type": "RUN_SCRIPT", "project": PROJECT, "script": show}),
                     "function secret(x) { return x + 1; }|2")
    with admin_conn() as admin:
        check_status("drop the library", admin.send({"type": "DELETE_PROCEDURE", "project": PROJECT,
                                                     "name": "lib_hidden"}), "OK")


def test_procedure_imports(conn: Conn):
    section("Shared code between procedures (procedures/<name>)")

    check_status("install a library of helpers",
                 conn.save_procedure("lib_fmt",
                                     "export function label(id) { return 'order:' + id; }\n"
                                     "export const VERSION = 2;"), "OK")

    check_status("install a procedure that imports the library",
                 conn.save_procedure("labeller",
                                     "import { label, VERSION } from 'procedures/lib_fmt';\n"
                                     "import args from 'args';\n"
                                     "return { text: label(args.id), v: VERSION };"), "OK")
    response = conn.call("labeller", {"id": "o9"})
    check_status("CALL_PROCEDURE resolves the import", response, "OK")
    check("the composed result is correct", response.get("result") == {"text": "order:o9", "v": 2},
          f"got {response.get('result')!r}")

    check_status("install a library that itself imports another",
                 conn.save_procedure("lib_wrap",
                                     "import { label } from 'procedures/lib_fmt';\n"
                                     "export function shout(id) { return label(id).toUpperCase(); }"), "OK")
    check_status("install a procedure two levels up",
                 conn.save_procedure("shouter",
                                     "import { shout } from 'procedures/lib_wrap';\n"
                                     "import args from 'args';\n"
                                     "return shout(args.id);"), "OK")
    check("a library may import a library", conn.call("shouter", {"id": "o1"}).get("result") == "ORDER:O1",
          f"got {conn.call('shouter', {'id': 'o1'}).get('result')!r}")

    listed = conn.send({"type": "LIST_PROCEDURES", "project": PROJECT})
    names = [p.get("name") for p in (listed.get("procedures") or [])]
    check("a library is listed like any other procedure", "lib_fmt" in names, f"got {names}")

    check_status("delete the library", conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT,
                                                  "name": "lib_fmt"}), "OK")
    failed = conn.call("labeller", {"id": "o9"})
    check("deleting the library breaks its importers at the next call",
          failed.get("errorCode") == "400-9" and "Cannot find module 'procedures/lib_fmt'" in (
              failed.get("message") or ""),
          f"got {failed.get('errorCode')} {failed.get('message')!r}")
    check_status("reinstalling the library fixes them again",
                 conn.save_procedure("lib_fmt", "export function label(id) { return 'order:' + id; }\n"
                                                "export const VERSION = 3;"), "OK")
    check("the importer picks up the new version",
          conn.call("labeller", {"id": "o9"}).get("result") == {"text": "order:o9", "v": 3},
          f"got {conn.call('labeller', {'id': 'o9'}).get('result')!r}")


def test_trigger_imports(conn: Conn):
    section("A trigger's procedure may import a library")
    check_status("install a library the trigger will use",
                 conn.save_procedure("lib_audit",
                                     "export function describe(event, id, actor) {\n"
                                     "    return event + ' on ' + id + ' by ' + actor;\n"
                                     "}"), "OK")
    check_status("install a trigger procedure that imports it",
                 conn.save_procedure("audit_via_lib",
                                     "import db from 'db';\n"
                                     "import args from 'args';\n"
                                     "import { describe } from 'procedures/lib_audit';\n"
                                     "db.save(db.name, '" + AUDIT + "', { _id: 'lib-' + args.id,\n"
                                     "    note: describe(args.event, args.id, args.actingUser),\n"
                                     "    definer: args.definer });\n"
                                     "return 'ok';"), "OK")
    check_status("point the trigger at it",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "audit_via_lib"), "OK")

    with user_conn(WRITER) as writer:
        check_status("the writer saves a document", writer.save_doc({"_id": "imp1", "n": 1}), "OK")
    row = await_doc(conn, "lib-imp1")
    check("the trigger's import resolved and it wrote the audit row", row.get("status") == "OK", f"got {row}")
    if row.get("status") == "OK":
        check("the library computed the note",
              row["document"].get("note") == f"CREATED on imp1 by {WRITER}", f"got {row['document']}")
        check("definer rights survive the import",
              row["document"].get("definer") == ADMIN_USERNAME, f"got {row['document']}")

    check_status("restore the original audit trigger",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "auditor"), "OK")


def test_trigger_import_failure(conn: Conn):
    section("A trigger whose import cannot be resolved")
    check_status("install a library",
                 conn.save_procedure("lib_gone", "export function tag(id) { return 'tagged-' + id; }"), "OK")
    check_status("install a trigger procedure that imports it",
                 conn.save_procedure("audit_needs_lib",
                                     "import db from 'db';\n"
                                     "import args from 'args';\n"
                                     "import { tag } from 'procedures/lib_gone';\n"
                                     "db.save(db.name, '" + AUDIT + "', { _id: 'gone-' + args.id,\n"
                                     "    note: tag(args.id) });\n"
                                     "return 'ok';"), "OK")
    check_status("point the trigger at it",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "audit_needs_lib"), "OK")
    check_status("a write fires it while the library is present", conn.save_doc({"_id": "ok1", "n": 1}), "OK")
    check("the trigger wrote its row", await_doc(conn, "gone-ok1").get("status") == "OK")

    check_status("delete the library the trigger's procedure imports",
                 conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "lib_gone"}), "OK")
    before = trigger_failures(conn)
    check_status("a write still succeeds with the trigger broken", conn.save_doc({"_id": "ok2", "n": 2}), "OK")
    missing = await_doc(conn, "gone-ok2", timeout=5.0)
    check("the trigger produced nothing", missing.get("status") != "OK",
          f"the run should have failed on the missing import, but a row appeared: {missing}")
    check("the failure is counted in the stats", trigger_failures(conn) > before,
          f"failures did not increase from {before}")

    check_status("restore the original audit trigger",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "auditor"), "OK")


def test_trigger_failure_logs_a_stack(conn: Conn, log_path: str):
    section("A failing trigger names where it failed")
    check_status("install a procedure that throws two frames deep",
                 conn.save_procedure("audit_explodes",
                                     "function inner() {\n"
                                     "  throw new Error('trigger blew up');\n"
                                     "}\n"
                                     "function outer() {\n"
                                     "  inner();\n"
                                     "}\n"
                                     "outer();"), "OK")
    check_status("point the trigger at it",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "audit_explodes"), "OK")
    before = trigger_failures(conn)
    check_status("a write still succeeds with the trigger throwing",
                 conn.save_doc({"_id": "stacked1", "n": 1}), "OK")
    bu.wait_until(lambda: trigger_failures(conn) > before, 15.0, 0.2)
    check("the failure is counted", trigger_failures(conn) > before, f"failures did not increase from {before}")

    log = bu.read_log(log_path)
    line = next((entry for entry in log.splitlines()
                 if "TRIGGER name=audit_writes" in entry and "trigger blew up" in entry), "")
    check("the trigger's failure line carries a stack", "stack=[" in line, f"line={line!r}")
    check("the stack names the throwing function", "inner (" in line, f"line={line!r}")
    check("the line names the procedure the trigger ran", "procedureName=audit_explodes" in line, f"line={line!r}")
    fields = {name: value for name, _, value in (part.partition("=") for part in line.split())}
    check("and tells the script run's id from the recorded trigger run's",
          bool(fields.get("runId")) and fields["runId"] != fields.get("triggerRunId"), f"line={line!r}")

    check_status("restore the original audit trigger",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "auditor"), "OK")


def trigger_failures(conn: Conn) -> int:
    stats = conn.send({"type": "GET_PROJECT_STATS"}).get("stats", {}).get("triggers", {})
    return stats.get("failed", 0)


def test_batch_mode(conn: Conn):
    section("Batch mode")
    check_status("install a batch counter", conn.save_procedure("batch_counter",
                 "import db from 'db'; import args from 'args';"
                 "db.save(db.name, '" + AUDIT + "', { _id: 'batch-' + args.documents.length,"
                 " count: args.documents.length }); return 'ok';"), "OK")
    check_status("switch the trigger to batch mode",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "batch_counter", mode="BATCH"), "OK")
    docs = [{"_id": f"b{i}", "n": i} for i in range(4)]
    check_status("bulk save four documents",
                 conn.send({"type": "BULK_SAVE", "project": PROJECT, "collection": COLL, "documents": docs}),
                 "OK")
    row = await_doc(conn, "batch-4")
    check("batch mode fired once with the whole batch", row.get("status") == "OK", f"got {row}")


def test_batch_deleted_trigger_fires_once_per_transaction(conn: Conn):
    section("A batch DELETED trigger fires once for a transaction's deletes")
    check_status("create a collection for it", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": BATCH_DELETE_COLL}), "OK")
    check_status("install a batch delete counter", conn.save_procedure("batch_delete_counter",
                 "import db from 'db'; import args from 'args';"
                 "db.save(db.name, '" + AUDIT + "', { _id: 'batchdel-' + args.documents.length,"
                 " count: args.documents.length }); return 'ok';"), "OK")
    check_status("watch its deletes in batch mode",
                 conn.save_trigger("batch_deletes_watch", ["DELETED"], "batch_delete_counter",
                                   coll=BATCH_DELETE_COLL, mode="BATCH"), "OK")
    for doc_id in ("bd1", "bd2", "bd3"):
        check_status(f"write {doc_id}", conn.save_doc({"_id": doc_id, "n": 1}, coll=BATCH_DELETE_COLL), "OK")

    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    for doc_id in ("bd1", "bd2", "bd3"):
        check_status(f"delete {doc_id} in it", conn.send(
            {"type": "DELETE", "project": PROJECT, "collection": BATCH_DELETE_COLL, "_id": doc_id}), "OK")
    check_status("commit", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")

    row = await_doc(conn, "batchdel-3")
    check("the batch run received all three deleted documents", row.get("status") == "OK", f"got {row}")
    check("and no single-document run fired", await_absent(conn, "batchdel-1").get("status") != "OK")
    conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": BATCH_DELETE_COLL,
               "name": "batch_deletes_watch"})


def test_deleted_trigger_fires_per_document_of_a_conditional_delete(conn: Conn):
    section("A DELETE with a condition fires the DELETED trigger once per deleted document")
    check_status("create a collection for it", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": WHERE_DELETE_COLL}), "OK")
    check_status("install a per-document delete recorder", conn.save_procedure("where_delete_recorder",
                 "import db from 'db'; import args from 'args';"
                 "db.save(db.name, '" + AUDIT + "', { _id: 'wheredel-' + args.id, kind: args.document.kind });"
                 " return 'ok';"), "OK")
    check_status("watch its deletes",
                 conn.save_trigger("where_deletes_watch", ["DELETED"], "where_delete_recorder",
                                   coll=WHERE_DELETE_COLL), "OK")
    for doc_id, kind in (("wd1", "old"), ("wd2", "old"), ("wd3", "new")):
        check_status(f"write {doc_id}", conn.save_doc({"_id": doc_id, "kind": kind}, coll=WHERE_DELETE_COLL), "OK")

    reply = conn.send({"type": "DELETE", "project": PROJECT, "collection": WHERE_DELETE_COLL,
                       "condition": {"fieldOperatorType": "EQUALS", "field": "kind", "value": "old"}})
    check_field("the condition deleted the two old documents", reply, "deletedCount", 2)

    for doc_id in ("wd1", "wd2"):
        row = await_doc(conn, "wheredel-" + doc_id)
        check(f"the trigger received {doc_id} as it was before the delete",
              row.get("status") == "OK" and (row.get("document") or {}).get("kind") == "old", f"got {row}")
    check("no run fired for the document the condition kept",
          await_absent(conn, "wheredel-wd3").get("status") != "OK")
    conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": WHERE_DELETE_COLL,
               "name": "where_deletes_watch"})


def test_updated_trigger_fires_per_document_of_a_conditional_save(conn: Conn):
    section("A SAVE with a condition fires the UPDATED trigger once per updated document")
    check_status("create a collection for it", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": WHERE_UPDATE_COLL}), "OK")
    check_status("install a per-document update recorder", conn.save_procedure("where_update_recorder",
                 "import db from 'db'; import args from 'args';"
                 "db.save(db.name, '" + AUDIT + "', { _id: 'whereupd-' + args.id, kind: args.document.kind,"
                 " size: args.document.size });"
                 " return 'ok';"), "OK")
    check_status("watch its updates",
                 conn.save_trigger("where_updates_watch", ["UPDATED"], "where_update_recorder",
                                   coll=WHERE_UPDATE_COLL), "OK")
    for doc_id, kind in (("wu1", "old"), ("wu2", "old"), ("wu3", "new")):
        check_status(f"write {doc_id}", conn.save_doc({"_id": doc_id, "kind": kind, "size": 3},
                                                      coll=WHERE_UPDATE_COLL), "OK")

    reply = conn.send({"type": "SAVE", "project": PROJECT, "collection": WHERE_UPDATE_COLL,
                       "condition": {"fieldOperatorType": "EQUALS", "field": "kind", "value": "old"},
                       "document": {"kind": "renewed"}})
    check_field("the condition updated the two old documents", reply, "updatedCount", 2)

    for doc_id in ("wu1", "wu2"):
        row = await_doc(conn, "whereupd-" + doc_id)
        body = row.get("document") or {}
        check(f"the trigger received {doc_id} merged, its size kept",
              row.get("status") == "OK" and body.get("kind") == "renewed" and body.get("size") == 3, f"got {row}")
    check("no run fired for the document the condition kept",
          await_absent(conn, "whereupd-wu3").get("status") != "OK")
    check_field("a set by _id updates wu3",
                bu.change_fields(conn, PROJECT, WHERE_UPDATE_COLL, "wu3", [bu.increment("size", 4)]), "updatedCount", 1)
    body = await_doc(conn, "whereupd-wu3").get("document") or {}
    check("the trigger received wu3 with the computed size", body.get("size") == 7, f"got {body}")
    conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": WHERE_UPDATE_COLL,
               "name": "where_updates_watch"})


def test_a_refused_insert_fires_nothing(conn: Conn):
    section("A SAVE with failOnUpdate refused for an existing _id runs no trigger")
    check_status("create a collection for it", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": INSERT_COLL}), "OK")
    check_status("write the document the insert collides with",
                 conn.save_doc({"_id": "taken", "kind": "original"}, coll=INSERT_COLL), "OK")
    check_status("install an update recorder", conn.save_procedure("insert_update_recorder",
                 "import db from 'db'; import args from 'args';"
                 "db.save(db.name, '" + AUDIT + "', { _id: 'insert-after-' + args.id });"
                 " return 'ok';"), "OK")
    check_status("watch its writes", conn.save_trigger("insert_watch", ["CREATED", "UPDATED"],
                                                       "insert_update_recorder", coll=INSERT_COLL), "OK")
    check_status("guard its writes with a veto of every overwrite", install_before(
        conn, "insert_trigger", "insert_overwrite_veto",
        "export default (d) => { if (d.kind === 'overwrite') { throw new Error('vetoed'); } return d; };",
        ["CREATED", "UPDATED"], coll=INSERT_COLL), "OK")

    reply = conn.send({"type": "SAVE", "project": PROJECT, "collection": INSERT_COLL, "failOnUpdate": True,
                       "document": {"_id": "taken", "kind": "overwrite"}})
    check_code("the insert of an existing id -> 409-18, not the before trigger's 400-21", reply, "ERROR", "409-18")
    check("no after trigger fired for it", await_absent(conn, "insert-after-taken").get("status") != "OK")
    check_field("the document is unchanged", conn.send(
        {"type": "FIND_BY_ID", "project": PROJECT, "collection": INSERT_COLL, "_id": "taken"}),
        "document.kind", "original")

    check_status("an insert of a new id is accepted", conn.send(
        {"type": "SAVE", "project": PROJECT, "collection": INSERT_COLL, "failOnUpdate": True,
         "document": {"_id": "fresh", "kind": "new"}}), "OK")
    check("its after trigger fired", await_doc(conn, "insert-after-fresh").get("status") == "OK")
    for name in ("insert_watch", "insert_trigger"):
        conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": INSERT_COLL, "name": name})


def test_cascade(conn: Conn):
    section("Cascade control")
    check_status("install a self-writing procedure", conn.save_procedure("cascader",
                 "import db from 'db'; import args from 'args';"
                 "db.save(db.name, '" + COLL + "', { _id: 'gen-' + args.depth, depth: args.depth });"
                 "db.save(db.name, '" + AUDIT + "', { _id: 'cascade-' + args.depth, depth: args.depth });"
                 "return 'ok';"), "OK")

    check_status("install it with cascade off",
                 conn.save_trigger("cascade_test", ["CREATED", "UPDATED"], "cascader"), "OK")
    check_status("seed a write", conn.save_doc({"_id": "cascade-seed", "n": 1}), "OK")
    first = await_doc(conn, "cascade-0")
    check("the trigger fired once", first.get("status") == "OK", f"got {first}")
    second = await_absent(conn, "cascade-1")
    check("and did not cascade with allowCascade off", second.get("status") != "OK", f"got {second}")

    check_status("turn cascade on",
                 conn.save_trigger("cascade_test", ["CREATED", "UPDATED"], "cascader", allowCascade=True), "OK")
    check_status("seed another write", conn.save_doc({"_id": "cascade-seed-2", "n": 1}), "OK")
    depth_one = await_doc(conn, "cascade-1")
    check("it cascaded one level", depth_one.get("status") == "OK", f"got {depth_one}")
    beyond = await_absent(conn, f"cascade-{TRIGGER_MAX_DEPTH + 1}", settle=4.0)
    check(f"and terminated at triggerMaxDepth={TRIGGER_MAX_DEPTH}", beyond.get("status") != "OK", f"got {beyond}")
    check_status("remove the cascading trigger",
                 conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL,
                            "name": "cascade_test"}), "OK")


def install_before(conn: Conn, name, procedure, source, events, coll=COLL):
    check_status(f"install the {procedure} procedure", conn.save_procedure(procedure, source), "OK")
    return conn.save_trigger(name, events, procedure, coll=coll, timing="BEFORE")


def drop_before(conn: Conn, name, coll=COLL):
    conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": coll, "name": name})


def test_before_triggers(conn: Conn):
    section("Before triggers - the happy path")
    check_status("install a normalizing before trigger",
                 install_before(conn, "normalize", "normalizer",
                              "export default (doc) => ({ ...doc, total: doc.qty * doc.price });",
                              ["CREATED", "UPDATED"]), "OK")
    listed = conn.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": COLL})
    timings = [x.get("timing") for x in listed.get("triggers", []) if x.get("name") == "normalize"]
    check("the row reports its timing", timings == ["BEFORE"], f"got {listed.get('triggers')}")

    saved = conn.save_doc({"_id": "h1", "qty": 2, "price": 10})
    check_status("the write succeeds", saved, "OK")
    stored = conn.find("h1")
    check("the stored document carries the computed field",
          (stored.get("document") or {}).get("total") == 20, f"got {stored}")

    check_status("a before trigger returning nothing accepts unchanged",
                 install_before(conn, "noop_trigger", "nooptrigger", "export default (doc) => { };",
                              ["CREATED", "UPDATED"]),
                 "OK")
    drop_before(conn, "normalize")
    check_status("write again", conn.save_doc({"_id": "h2", "qty": 3, "price": 4}), "OK")
    unchanged = conn.find("h2")
    check("the document is untouched", "total" not in (unchanged.get("document") or {}), f"got {unchanged}")
    drop_before(conn, "noop_trigger")


CUSTOM_SPELLINGS = {"loc": "#geo(45,-122)", "at": "#datetime(2024-01-01T10:00:00)",
                    "time": "#time(10:00:00)", "vec": "#vector(1,2)"}


def test_before_trigger_preserves_custom_spelling(conn: Conn):
    section("Before triggers - a custom value the before trigger never touched keeps its spelling")
    check_status("install a before trigger that rebuilds the document",
                 install_before(conn, "spread_trigger", "spreader",
                              "export default (doc) => ({ ...doc, touched: true });",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("write custom values through it", conn.save_doc({"_id": "spell1", **CUSTOM_SPELLINGS}), "OK")
    stored = conn.find("spell1").get("document") or {}
    check("the before trigger ran", stored.get("touched") is True, f"got {stored}")
    for field, spelling in CUSTOM_SPELLINGS.items():
        check(f"the {field} value is stored exactly as written", stored.get(field) == spelling,
              f"expected {spelling!r}, got {stored.get(field)!r}")
    distinct = conn.send({"type": "AGGREGATE", "project": PROJECT, "collection": COLL, "pipeline": [
        {"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "_id", "value": "spell1"}},
        {"type": "DISTINCT", "field": "loc"}]})
    check("DISTINCT yields the written spelling",
          [row.get("loc") for row in distinct.get("results") or []] == [CUSTOM_SPELLINGS["loc"]], f"got {distinct}")
    drop_before(conn, "spread_trigger")


def test_a_before_trigger_getter_is_stored_like_db_save_stores_it(conn: Conn):
    section("Before triggers - a getter on the replacement is read, as db.save reads it")
    check_status("install a before trigger whose replacement computes a field through a getter",
                 install_before(conn, "getter_trigger", "gettered",
                              "export default (doc) => ({ ...doc, get total() { return doc.qty * doc.price; } });",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("write through the before trigger", conn.save_doc({"_id": "getter1", "qty": 2, "price": 10}), "OK")
    triggered = conn.find("getter1").get("document") or {}
    check("the before trigger's getter value is stored", triggered.get("total") == 20, f"got {triggered}")
    drop_before(conn, "getter_trigger")
    check_status("install a procedure that saves the same shape with db.save",
                 conn.save_procedure("getter_saver", "import db from 'db';"
                                     "const doc = { _id: 'getter2', qty: 2, price: 10 };"
                                     "db.save(db.name, '" + AUDIT + "', { ...doc, get total() { return doc.qty * doc.price; } });"
                                     "return 'saved';"), "OK")
    check_status("run it", conn.call("getter_saver"), "OK")
    saved = conn.find("getter2", coll=AUDIT).get("document") or {}
    check("db.save stores the same getter value", saved.get("total") == triggered.get("total"),
          f"before trigger stored {triggered.get('total')!r}, db.save stored {saved.get('total')!r}")


def test_before_trigger_veto(conn: Conn):
    section("Before triggers - veto")
    check_status("install a vetoing before trigger",
                 install_before(conn, "require_customer", "requirecustomer",
                              "export default (doc) => { if (!doc.customerId) {"
                              " throw new Error('customerId is required'); } };",
                              ["CREATED", "UPDATED"]), "OK")
    rejected = conn.save_doc({"_id": "v1", "qty": 1})
    check_code("a non-compliant write is refused", rejected, "ERROR", "400-21")
    check("the message carries the thrown text", "customerId is required" in (rejected.get("message") or ""),
          f"got {rejected}")
    check("and nothing was written", conn.find("v1").get("status") != "OK")
    check_status("a compliant write still succeeds",
                 conn.save_doc({"_id": "v2", "qty": 1, "customerId": "c1"}), "OK")
    check("it is stored", conn.find("v2").get("status") == "OK")
    drop_before(conn, "require_customer")


def test_before_trigger_contract(conn: Conn):
    section("Before triggers - the return contract")
    cases = [
        ("returns a number", "export default (doc) => 42;"),
        ("returns a string", "export default (doc) => 'nope';"),
        ("returns an array", "export default (doc) => [1, 2];"),
        ("returns false", "export default (doc) => false;"),
        ("changes _id", "export default (doc) => ({ ...doc, _id: 'somewhere-else' });"),
    ]
    for index, (label, source) in enumerate(cases):
        check_status(f"install a before trigger that {label}",
                     install_before(conn, "contract", f"contract{index}", source, ["CREATED", "UPDATED"]), "OK")
        check_code(f"a before trigger that {label} refuses the write",
                   conn.save_doc({"_id": f"c{index}", "qty": 1}), "ERROR", "400-21")
        check(f"and nothing was written for {label}", conn.find(f"c{index}").get("status") != "OK")
    drop_before(conn, "contract")

    check_status("seed a document to delete", conn.save_doc({"_id": "cd1", "qty": 1}), "OK")
    check_status("install a DELETED before trigger that returns a document",
                 install_before(conn, "del_returns", "delreturns", "export default (doc) => ({ ...doc });",
                              ["DELETED"]), "OK")
    refused = conn.send({"type": "DELETE", "project": PROJECT, "collection": COLL, "_id": "cd1"})
    check_code("returning a document on DELETED is refused", refused, "ERROR", "400-21")
    check("the document survives", conn.find("cd1").get("status") == "OK")
    drop_before(conn, "del_returns")


def test_before_trigger_sees_the_same_id_in_and_out_of_a_transaction(conn: Conn):
    section("Before triggers - an id-less write hands the before trigger its generated _id either way")
    check_status("install a before trigger that records the _id it saw",
                 install_before(conn, "id_seer", "idseer", "export default (doc) => ({ ...doc, seenId: doc._id });",
                              ["CREATED"]), "OK")
    saved = conn.send({"type": "SAVE", "project": PROJECT, "collection": COLL, "document": {"qty": 1}})
    check_status("an id-less save outside a transaction succeeds", saved, "OK")
    stored = conn.find(saved.get("_id")).get("document") or {}
    check("the before trigger saw the _id the document is stored under", stored.get("seenId") == saved.get("_id"),
          f"saved={saved.get('_id')!r} seen={stored.get('seenId')!r}")
    drop_before(conn, "id_seer")

    check_status("install a before trigger that returns a fresh document with no _id",
                 install_before(conn, "id_dropper", "iddropper", "export default () => ({ fresh: true });",
                              ["CREATED"]), "OK")
    check_code("outside a transaction the before trigger's dropped _id is refused",
               conn.send({"type": "SAVE", "project": PROJECT, "collection": COLL, "document": {"qty": 1}}),
               "ERROR", "400-21")
    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_code("inside a transaction the same before trigger is refused the same way",
               conn.send({"type": "SAVE", "project": PROJECT, "collection": COLL, "document": {"qty": 1}}),
               "ERROR", "400-21")
    check_status("roll back", conn.send({"type": "ROLLBACK_TRANSACTION"}), "OK")
    drop_before(conn, "id_dropper")


def test_before_trigger_schema_recheck(conn: Conn):
    section("Before triggers - a replacement is re-validated")
    schema = {"type": "object", "properties": {"qty": {"type": "number"}}, "required": ["qty"],
              "additionalProperties": False}
    check_status("install a schema", conn.send(
        {"type": "SAVE_SCHEMA", "project": PROJECT, "collection": "triggered", "schema": schema}),
                 "OK")         if False else None
    check_status("create a schema-guarded collection",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": "guarded"}), "OK")
    check_status("save the schema", conn.send(
        {"type": "SAVE_SCHEMA", "project": PROJECT, "collection": "guarded", "schema": schema}), "OK")
    check_status("install a before trigger that adds a forbidden field",
                 install_before(conn, "sneak", "sneaky", "export default (doc) => ({ ...doc, extra: 1 });",
                              ["CREATED", "UPDATED"], coll="guarded"), "OK")
    rejected = conn.save_doc({"_id": "g1", "qty": 1}, coll="guarded")
    check_code("a replacement failing the schema is refused", rejected, "ERROR", "400-21")
    check("and nothing was written", conn.find("g1", coll="guarded").get("status") != "OK")
    drop_before(conn, "sneak", coll="guarded")


DEEP_REPLACEMENT_TRIGGER = ("export default (doc) => { let o = {}; for (let i = 0; i < 200; i++) { o = { a: o }; }"
                         " return { ...doc, deep: o }; };")


def test_before_trigger_replacement_depth(conn: Conn):
    section("Before triggers - a replacement is held to the request nesting cap")
    check_status("install a before trigger that nests its replacement 200 levels deep",
                 install_before(conn, "nester", "nesting", DEEP_REPLACEMENT_TRIGGER, ["CREATED", "UPDATED"]), "OK")
    check_code("a plain save is refused", conn.save_doc({"_id": "deep1", "qty": 1}), "ERROR", "400-21")
    check("and nothing was written", conn.find("deep1").get("status") != "OK")
    check_code("a bulk save is refused", conn.send(
        {"type": "BULK_SAVE", "project": PROJECT, "collection": COLL,
         "documents": [{"_id": "deep2", "qty": 1}, {"_id": "deep3", "qty": 2}]}), "ERROR", "400-21")
    check("and neither document was written",
          conn.find("deep2").get("status") != "OK" and conn.find("deep3").get("status") != "OK")
    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_code("inside a transaction the save is refused the same way", conn.send(
        {"type": "SAVE", "project": PROJECT, "collection": COLL, "document": {"_id": "deep4", "qty": 1}}),
               "ERROR", "400-21")
    check_status("roll back", conn.send({"type": "ROLLBACK_TRANSACTION"}), "OK")
    check("and nothing was written", conn.find("deep4").get("status") != "OK")
    drop_before(conn, "nester")


def test_before_trigger_on_delete(conn: Conn):
    section("Before triggers - delete")
    check_status("seed a locked document", conn.save_doc({"_id": "d1", "qty": 1, "locked": True}), "OK")
    check_status("seed an unlocked one", conn.save_doc({"_id": "d2", "qty": 1, "locked": False}), "OK")
    check_status("install a delete guard",
                 install_before(conn, "guard_delete", "guarddelete",
                              "export default (doc) => { if (doc.locked) { throw new Error('locked'); } };",
                              ["DELETED"]), "OK")
    refused = conn.send({"type": "DELETE", "project": PROJECT, "collection": COLL, "_id": "d1"})
    check_code("deleting a locked document is refused", refused, "ERROR", "400-21")
    check("the locked document survives", conn.find("d1").get("status") == "OK")
    guarded = {"fieldOperatorType": "EQUALS", "field": "qty", "value": 1}
    refused = conn.send({"type": "DELETE", "project": PROJECT, "collection": COLL, "condition": guarded})
    check_code("a condition matching the locked document is refused whole", refused, "ERROR", "400-21")
    check("the unlocked match survives the refused conditional delete", conn.find("d2").get("status") == "OK")
    check_status("deleting an unlocked one succeeds",
                 conn.send({"type": "DELETE", "project": PROJECT, "collection": COLL, "_id": "d2"}), "OK")
    check("it is gone", conn.find("d2").get("status") != "OK")
    drop_before(conn, "guard_delete")


def test_before_trigger_on_conditional_save(conn: Conn):
    section("Before triggers - SAVE with a condition")
    check_status("seed two documents to update", conn.send(
        {"type": "BULK_SAVE", "project": PROJECT, "collection": COLL,
         "documents": [{"_id": "cs1", "batch": "cs", "qty": 2, "price": 5},
                     {"_id": "cs2", "batch": "cs", "qty": 3, "price": 5}]}), "OK")
    check_status("install a recomputing, guarding update before trigger",
                 install_before(conn, "cs_guard", "csguard",
                              "export default (doc) => { if (doc.price < 0) { throw new Error('negative'); }"
                              " return { ...doc, total: doc.qty * doc.price }; };",
                              ["UPDATED"]), "OK")
    batch = {"fieldOperatorType": "EQUALS", "field": "batch", "value": "cs"}
    reply = conn.send({"type": "SAVE", "project": PROJECT, "collection": COLL, "condition": batch,
                       "document": {"price": 10}})
    check_field("both documents are updated", reply, "updatedCount", 2)
    for doc_id, total in (("cs1", 20), ("cs2", 30)):
        body = conn.find(doc_id).get("document") or {}
        check(f"the before trigger saw {doc_id} merged and recomputed its total",
              body.get("total") == total, f"got {body}")
    refused = conn.send({"type": "SAVE", "project": PROJECT, "collection": COLL, "condition": batch,
                         "document": {"price": -1}})
    check_code("a merge the before trigger rejects is refused whole", refused, "ERROR", "400-21")
    check("and no document took the refused price",
          all((conn.find(i).get("document") or {}).get("price") == 10 for i in ("cs1", "cs2")))
    check_field("a set by _id reaches the before trigger with the computed price",
                bu.change_fields(conn, PROJECT, COLL, "cs1", [bu.increment("price", 1)]), "updatedCount", 1)
    body = conn.find("cs1").get("document") or {}
    check("the trigger recomputed the total from it", body.get("price") == 11 and body.get("total") == 22,
          f"got {body}")
    check_code("a computed price the before trigger rejects is refused whole",
               bu.change_fields(conn, PROJECT, COLL, batch, [bu.increment("price", -100)]), "ERROR", "400-21")
    check("and both documents keep their price",
          [(conn.find(i).get("document") or {}).get("price") for i in ("cs1", "cs2")] == [11, 10])
    drop_before(conn, "cs_guard")


def test_before_trigger_bulk_save(conn: Conn):
    section("Before triggers - bulk save")
    check_status("install a counting before trigger",
                 install_before(conn, "bulk_calc", "bulkcalc",
                              "let opened = 0; opened++;"
                              " export default (doc) => ({ ...doc, total: doc.qty * 2, opened: opened });",
                              ["CREATED", "UPDATED"]), "OK")
    docs = [{"_id": f"bk{i}", "qty": i} for i in range(10)]
    check_status("bulk save ten documents", conn.send(
        {"type": "BULK_SAVE", "project": PROJECT, "collection": COLL, "documents": docs}), "OK")
    first = (conn.find("bk1").get("document") or {})
    last = (conn.find("bk9").get("document") or {})
    check("every document carries the computed field", first.get("total") == 2 and last.get("total") == 18,
          f"got {first} / {last}")
    check("the module body evaluated once for the whole batch",
          first.get("opened") == 1 and last.get("opened") == 1, f"got {first} / {last}")
    drop_before(conn, "bulk_calc")

    check_status("install a before trigger that vetoes the fourth document",
                 install_before(conn, "bulk_veto", "bulkveto",
                              "export default (doc) => { if (doc.qty === 3) { throw new Error('no'); } };",
                              ["CREATED", "UPDATED"]), "OK")
    batch = [{"_id": f"bv{i}", "qty": i} for i in range(10)]
    check_code("the whole request is refused", conn.send(
        {"type": "BULK_SAVE", "project": PROJECT, "collection": COLL, "documents": batch}), "ERROR", "400-21")
    stored = [i for i in range(10) if conn.find(f"bv{i}").get("status") == "OK"]
    check("not one document from the batch was stored", stored == [], f"stored {stored}")
    drop_before(conn, "bulk_veto")

    check_status("seed the document a colliding _id would redirect onto",
                 conn.save_doc({"_id": "BB", "qty": 1, "owner": "untouched"}), "OK")
    check_status("seed the document the client is updating", conn.save_doc({"_id": "Aa", "qty": 1}), "OK")
    check_status("install a before trigger that swaps _id for one sharing its hash code",
                 install_before(conn, "bulk_collide", "bulkcollide",
                              "export default (doc) => ({ ...doc, _id: doc._id === 'Aa' ? 'BB' : doc._id,"
                              " owner: 'trigger' });",
                              ["CREATED", "UPDATED"]), "OK")
    check_code("a bulk entry whose _id the before trigger changed is refused", conn.send(
        {"type": "BULK_SAVE", "project": PROJECT, "collection": COLL, "documents": [{"_id": "Aa", "qty": 2}]}),
        "ERROR", "400-21")
    check_code("the same swap is refused on a single save", conn.save_doc({"_id": "Aa", "qty": 3}), "ERROR",
               "400-21")
    victim = conn.find("BB").get("document") or {}
    check("the unrelated document is unchanged", victim.get("owner") == "untouched", f"got {victim}")
    drop_before(conn, "bulk_collide")


def test_refused_bulk_insert_runs_no_trigger(conn: Conn):
    section("A refused bulk insert runs no trigger")
    coll = "bulk_insert"
    check_status("create the collection",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": coll}), "OK")
    check_status("seed a document", conn.save_doc({"_id": "taken", "qty": 1}, coll=coll), "OK")
    check_status("install a before trigger that vetoes everything",
                 install_before(conn, "insert_veto", "insertveto", "export default () => { throw new Error('ran'); };",
                              ["CREATED", "UPDATED"], coll=coll), "OK")
    batch = {"type": "BULK_SAVE", "project": PROJECT, "collection": coll, "failOnUpdate": True}
    check_code("the existing id is reported, so the before trigger never ran", conn.send(
        {**batch, "documents": [{"_id": "fresh"}, {"_id": "taken"}]}), "ERROR", "409-18")
    check_code("a batch without one does reach the before trigger", conn.send(
        {**batch, "documents": [{"_id": "fresh"}]}), "ERROR", "400-21")
    drop_before(conn, "insert_veto", coll=coll)

    check_status("save a marking procedure", conn.save_procedure(
        "insertmark", "import args from 'args'; import db from 'db';"
                      f" db.save(db.name, '{coll}', {{ _id: 'mark-' + args.id }});"), "OK")
    check_status("install an after trigger",
                 conn.save_trigger("insert_mark", ["CREATED", "UPDATED"], "insertmark", coll=coll), "OK")
    check_code("a refused batch", conn.send({**batch, "documents": [{"_id": "refused"}, {"_id": "taken"}]}), "ERROR",
               "409-18")
    check_status("an accepted batch", conn.send({**batch, "documents": [{"_id": "accepted"}]}), "OK")
    check("the accepted batch fires the trigger",
          bu.wait_until(lambda: conn.find("mark-accepted", coll=coll).get("status") == "OK", 15.0, 0.2))
    marks = [doc_id for doc_id in ("refused", "taken") if conn.find(f"mark-{doc_id}", coll=coll).get("status") == "OK"]
    check("the refused one fired nothing", marks == [], f"marks={marks}")

    reply = conn.send({"type": "RUN_SCRIPT", "project": PROJECT, "script":
        "import db from 'db';\n"
        "const added = db.bulkInsert(db.name, '" + coll + "', [{ _id: 's1' }, { _id: 's2' }]);\n"
        "let caught = null;\n"
        "try { db.bulkInsert(db.name, '" + coll + "', [{ _id: 's3' }, { _id: 's2' }]); }\n"
        "catch (error) { caught = error.message; }\n"
        "return { added, caught, s3: db.findById(db.name, '" + coll + "', 's3') };"})
    check_status("a script that catches a refused db.bulkInsert", reply, "OK")
    result = reply.get("result") or {}
    check("the first batch reports its ids", result.get("added") == {"insertedIds": ["s1", "s2"], "updatedIds": []},
          f"got {reply}")
    check("the caught error names the existing id and nothing was written",
          "s2" in (result.get("caught") or "") and result.get("s3") is None, f"got {reply}")
    conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": coll, "name": "insert_mark"})


COUNTED_COLL = "bulk_counted"
COUNTING_TRIGGER = "let calls = 0; export default (doc) => ({ ...doc, call: ++calls });"


def calls_of(conn: Conn, ids, coll=COLL):
    return [(conn.find(doc_id, coll=coll).get("document") or {}).get("call") for doc_id in ids]


def test_before_trigger_bulk_save_in_a_transaction(conn: Conn):
    section("Before triggers - a bulk save shares one context inside a transaction and a trigger too")
    check_status("install a before trigger counting its calls",
                 install_before(conn, "bulk_count", "bulkcount", COUNTING_TRIGGER, ["CREATED", "UPDATED"]), "OK")
    check_status("bulk save three documents outside a transaction", conn.send(
        {"type": "BULK_SAVE", "project": PROJECT, "collection": COLL,
         "documents": [{"_id": f"bo{i}", "qty": i} for i in range(3)]}), "OK")
    check("outside a transaction the calls are numbered 1..3",
          calls_of(conn, ["bo0", "bo1", "bo2"]) == [1, 2, 3], f"got {calls_of(conn, ['bo0', 'bo1', 'bo2'])}")

    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_status("bulk save three documents inside it", conn.send(
        {"type": "BULK_SAVE", "project": PROJECT, "collection": COLL,
         "documents": [{"_id": f"bt{i}", "qty": i} for i in range(3)]}), "OK")
    check_status("commit", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    check("inside a transaction the calls are numbered 1..3 as well",
          calls_of(conn, ["bt0", "bt1", "bt2"]) == [1, 2, 3], f"got {calls_of(conn, ['bt0', 'bt1', 'bt2'])}")
    drop_before(conn, "bulk_count")

    check_status("create the collection a trigger bulk-saves into",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": COUNTED_COLL}), "OK")
    check_status("install the counting before trigger on it",
                 install_before(conn, "bulk_count_target", "bulkcounttarget", COUNTING_TRIGGER, ["CREATED", "UPDATED"],
                              coll=COUNTED_COLL), "OK")
    fan_out = ("import db from 'db'; import args from 'args';"
               " if (args.id === 'fanout') { db.bulkSave(db.name, '" + COUNTED_COLL + "',"
               " [{ _id: 'tg0' }, { _id: 'tg1' }, { _id: 'tg2' }]); }"
               " return 'ok';")
    check_status("install the fan-out procedure", conn.save_procedure("fanout", fan_out), "OK")
    check_status("install a trigger running it", conn.save_trigger("fan_out", ["CREATED"], "fanout"), "OK")
    check_status("write the document that fires it", conn.save_doc({"_id": "fanout", "qty": 1}), "OK")
    landed = await_doc(conn, "tg2", coll=COUNTED_COLL)
    check("the trigger's bulk save landed", landed.get("status") == "OK", f"got {landed}")
    check("a bulk save from a trigger numbers its calls 1..3 too",
          calls_of(conn, ["tg0", "tg1", "tg2"], coll=COUNTED_COLL) == [1, 2, 3],
          f"got {calls_of(conn, ['tg0', 'tg1', 'tg2'], coll=COUNTED_COLL)}")
    drop_before(conn, "fan_out")
    drop_before(conn, "bulk_count_target", coll=COUNTED_COLL)


def test_before_trigger_chaining(conn: Conn):
    section("Before triggers - chaining in name order")
    check_status("install the first before trigger",
                 install_before(conn, "a_stamp", "astamp", "export default (doc) => ({ ...doc, trail: 'a' });",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("install the second",
                 install_before(conn, "b_double", "bdouble",
                              "export default (doc) => ({ ...doc, trail: doc.trail + 'b' });",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("write", conn.save_doc({"_id": "ch1", "qty": 1}), "OK")
    check("the second before trigger saw the first before trigger's output",
          (conn.find("ch1").get("document") or {}).get("trail") == "ab", f"got {conn.find('ch1')}")
    drop_before(conn, "a_stamp")
    drop_before(conn, "b_double")

    check_status("install them again with the order flipped",
                 install_before(conn, "a_double", "adouble",
                              "export default (doc) => ({ ...doc, trail: (doc.trail || '') + 'b' });",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("and the stamper second",
                 install_before(conn, "b_stamp", "bstamp", "export default (doc) => ({ ...doc, trail: 'a' });",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("write again", conn.save_doc({"_id": "ch2", "qty": 1}), "OK")
    check("name order decided the chain, not install order",
          (conn.find("ch2").get("document") or {}).get("trail") == "a", f"got {conn.find('ch2')}")
    drop_before(conn, "a_double")
    drop_before(conn, "b_stamp")


def test_before_trigger_sandbox(conn: Conn):
    section("Before triggers - fail-closed")
    check_status("install a before trigger that never returns",
                 install_before(conn, "spin", "spinner", "export default (doc) => { while (true) { } };",
                              ["CREATED", "UPDATED"]), "OK")
    started = time.time()
    timed_out = conn.save_doc({"_id": "to1", "qty": 1})
    elapsed = time.time() - started
    check("a before trigger that never finishes refuses the write",
          timed_out.get("status") == "ERROR" and timed_out.get("errorCode") in ("408-1", "400-11"),
          f"got {timed_out}")
    check("and nothing was written", conn.find("to1").get("status") != "OK")
    check("it gave up near the configured budget", elapsed < 10, f"took {elapsed:.1f}s")
    drop_before(conn, "spin")


def test_before_trigger_no_db(conn: Conn):
    section("Before triggers - the capability boundary")
    check_status("install a before trigger that reaches for db",
                 install_before(conn, "needs_project", "needsdb",
                              "import db from 'db'; export default (doc) => doc;", ["CREATED", "UPDATED"]), "OK")
    refused = conn.save_doc({"_id": "nd1", "qty": 1})
    check_code("a before trigger with no db binding refuses the write", refused, "ERROR", "400-21")
    check("the message says db is unavailable there",
          "db is not available here" in (refused.get("message") or ""), f"got {refused}")
    drop_before(conn, "needs_project")

    check_status("install a shared library procedure",
                 conn.save_procedure("triggerlib", "export function tag(d) { return { ...d, via: 'lib' }; }"), "OK")
    check_status("install a before trigger that imports it",
                 install_before(conn, "uses_lib", "useslib",
                              "import { tag } from 'procedures/triggerlib';"
                              " export default (doc) => tag(doc);", ["CREATED", "UPDATED"]), "OK")
    check_status("the write succeeds", conn.save_doc({"_id": "nd2", "qty": 1}), "OK")
    check("the imported library ran", (conn.find("nd2").get("document") or {}).get("via") == "lib",
          f"got {conn.find('nd2')}")
    drop_before(conn, "uses_lib")


def test_a_before_trigger_does_not_change_the_scripts_suppressed_error(conn: Conn):
    section("Before triggers - a before trigger's realm never leaks into the script that triggered it")
    check_status("install a pass-through before trigger",
                 install_before(conn, "realm_trigger", "realmtrigger", "export default (doc) => doc;",
                              ["CREATED", "UPDATED"]),
                 "OK")
    script = ("import db from 'db';"
              f" db.save('{PROJECT}', '{COLL}', {{ _id: 'realm1', qty: 1 }});"
              " try { using a = { [Symbol.dispose]() { throw new Error('a'); } },"
              " b = { [Symbol.dispose]() { throw new Error('b'); } }; }"
              " catch (e) { return e instanceof SuppressedError; }"
              " return 'no error';")
    check_result("the script's SuppressedError is still its own realm's",
                 conn.send({"type": "RUN_SCRIPT", "project": PROJECT, "script": script}), True)
    drop_before(conn, "realm_trigger")


def test_before_trigger_in_transaction(conn: Conn):
    section("Before triggers - inside a transaction")
    check_status("install a normalizing before trigger",
                 install_before(conn, "tx_calc", "txcalc",
                              "export default (doc) => ({ ...doc, total: doc.qty * 5 });",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_status("buffer a save", conn.save_doc({"_id": "tx1", "qty": 3}), "OK")
    check_status("commit", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    check("the committed document is the before trigger's output",
          (conn.find("tx1").get("document") or {}).get("total") == 15, f"got {conn.find('tx1')}")
    drop_before(conn, "tx_calc")

    check_status("install a vetoing before trigger",
                 install_before(conn, "tx_veto", "txveto", "export default (doc) => { throw new Error('nope'); };",
                              ["CREATED", "UPDATED"]), "OK")
    check_status("start another transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_code("the buffered save is refused at buffer time", conn.save_doc({"_id": "tx2", "qty": 1}),
               "ERROR", "400-21")
    check_status("commit the empty transaction", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    check("nothing was written", conn.find("tx2").get("status") != "OK")
    drop_before(conn, "tx_veto")


def test_before_trigger_that_shrinks_an_oversized_document(conn: Conn):
    section("Before triggers - one that shrinks an oversized document is accepted in and out of a transaction")
    check_status("install a blob-stripping before trigger",
                 install_before(conn, "strip_blob", "stripblob",
                              "export default (doc) => { const { blob, ...rest } = doc; return rest; };",
                              ["CREATED", "UPDATED"]), "OK")
    blob = "x" * (1024 * 1024 + 100)
    check_status("an oversized standalone save is accepted once the before trigger shrinks it",
                 conn.save_doc({"_id": "shrunk_standalone", "blob": blob}), "OK")
    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_status("the same save is accepted at buffer time inside a transaction",
                 conn.save_doc({"_id": "shrunk_buffered", "blob": blob}), "OK")
    check_status("commit", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    for doc_id in ("shrunk_standalone", "shrunk_buffered"):
        stored = conn.find(doc_id).get("document") or {}
        check(f"{doc_id} was stored without the blob", stored.get("_id") == doc_id and "blob" not in stored,
              f"got keys {sorted(stored)}")
    drop_before(conn, "strip_blob")
    check_status("start a transaction without the before trigger", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_code("without it the oversized document is still refused", conn.save_doc({"_id": "too_big", "blob": blob}),
               "ERROR", "400-2")
    check_status("roll back", conn.send({"type": "ROLLBACK_TRANSACTION"}), "OK")


def test_before_trigger_validation(conn: Conn):
    section("Before triggers - validation")
    check_status("install a procedure to point at", conn.save_procedure("triggerproc",
                                                                          "export default (d) => d;"), "OK")
    check_code("an unknown timing is refused",
               conn.save_trigger("bad_timing", ["CREATED"], "triggerproc", timing="sideways"), "ERROR", "400-14")
    check_code("batch mode on a before trigger is refused",
               conn.save_trigger("bad_batch", ["CREATED"], "triggerproc", timing="BEFORE", mode="BATCH"),
               "ERROR", "400-14")
    check_code("allowCascade on a before trigger is refused",
               conn.save_trigger("bad_cascade", ["CREATED"], "triggerproc", timing="BEFORE", allowCascade=True),
               "ERROR", "400-14")
    check_code("a before trigger naming a missing procedure is refused",
               conn.save_trigger("bad_proc", ["CREATED"], "no_such_procedure", timing="BEFORE"), "NOT_FOUND", "404-8")


def test_before_trigger_definer_is_not_enforced(conn: Conn):
    section("Before triggers - the definer divergence")
    check_status("create a throwaway definer", conn.send({
        "type": "CREATE_USER", "username": "throwaway_definer", "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "MANAGE"}}), "OK")
    with user_conn("throwaway_definer") as definer:
        check_status("they install a before trigger",
                     install_before(definer, "throwaway", "throwawayproc",
                                  "export default (doc) => ({ ...doc, stamped: true });",
                                  ["CREATED", "UPDATED"]), "OK")
    check_status("delete the definer",
                 conn.send({"type": "DELETE_USER", "username": "throwaway_definer"}), "OK")
    check_status("a write still succeeds", conn.save_doc({"_id": "df1", "qty": 1}), "OK")
    check("the before trigger still ran despite the definer being gone",
          (conn.find("df1").get("document") or {}).get("stamped") is True, f"got {conn.find('df1')}")
    drop_before(conn, "throwaway")

    check_status("leave a vetoing before trigger installed for phase 2",
                 install_before(conn, "off_trigger", "offtrigger",
                              "export default (doc) => { throw new Error('always refuses'); };",
                              ["CREATED", "UPDATED"]), "OK")
    check_code("it refuses while the switches are on", conn.save_doc({"_id": "off0", "qty": 1}), "ERROR", "400-21")


def test_a_before_triggers_row_names_the_writer(conn: Conn):
    section("A refusing before trigger's history row names the writer, whose permissions it ran with")
    check_status(f"create {WRITER_ROWS_COLL}", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": WRITER_ROWS_COLL}), "OK")
    check_status("the admin installs a before trigger that refuses", install_before(
        conn, "refuses_writer", "refuseswriter", "export default (doc) => { throw new Error('not today'); };",
        ["CREATED"], coll=WRITER_ROWS_COLL), "OK")
    with user_conn(MANAGER) as writer:
        check_code("another user's write is refused",
                   writer.save_doc({"_id": "wr1", "n": 1}, coll=WRITER_ROWS_COLL), "ERROR", "400-21")
    rows = await_history(conn, kind="BEFORE_TRIGGER", name="refuses_writer")
    check("the refusal is recorded", len(rows) == 1, f"rows={rows!r}")
    row = rows[0] if rows else {}
    check("its username is the writer, not the definer", row.get("username") == MANAGER, f"row={row!r}")
    check("it names the procedure and the node",
          row.get("procedureName") == "refuseswriter" and row.get("nodeId") == "local", f"row={row!r}")
    drop_before(conn, "refuses_writer", coll=WRITER_ROWS_COLL)


def test_dry_run(conn: Conn):
    section("TEST_TRIGGER - the dry run")
    check_status("install a before trigger that logs and computes",
                 install_before(conn, "dry", "dryrun",
                              "export default (doc) => { console.log('checking ' + doc._id);"
                              " if (doc.qty < 0) { throw new Error('qty must not be negative'); }"
                              " if (doc.qty === 0) { return; }"
                              " return { ...doc, total: doc.qty * 7 }; };",
                              ["CREATED", "UPDATED"]), "OK")

    replaced = conn.test_trigger("dry", "CREATED", {"_id": "dr1", "qty": 2})
    check_status("a replacing verdict is OK", replaced, "OK")
    check("it reports replace", replaced.get("decision") == "REPLACE", f"got {replaced}")
    check("and returns the resulting document", (replaced.get("document") or {}).get("total") == 14,
          f"got {replaced}")
    check("it captures the console output", replaced.get("logs") == ["checking dr1"], f"got {replaced}")

    accepted = conn.test_trigger("dry", "CREATED", {"_id": "dr2", "qty": 0})
    check("an accepting verdict reports accept", accepted.get("decision") == "ACCEPT", f"got {accepted}")
    check("and echoes the document unchanged", (accepted.get("document") or {}).get("_id") == "dr2",
          f"got {accepted}")

    rejected = conn.test_trigger("dry", "CREATED", {"_id": "dr3", "qty": -1})
    check_status("a rejecting verdict is still an OK response", rejected, "OK")
    check("it reports reject", rejected.get("decision") == "REJECT", f"got {rejected}")
    check("with the thrown message", "qty must not be negative" in (rejected.get("reason") or ""),
          f"got {rejected}")
    check("and a stack naming where it broke", bool(rejected.get("stack")), f"got {rejected}")

    check("nothing was written", conn.find("dr1").get("status") != "OK")

    live = conn.save_doc({"_id": "dr4", "qty": 1})
    check_status("the live write succeeds", live, "OK")
    check("the live path returns no logs", "logs" not in live, f"got {live}")

    check_code("an unknown trigger is not found", conn.test_trigger("no_such", "CREATED", {"_id": "x"}),
               "NOT_FOUND", "404-9")
    check_code("an unknown event is refused", conn.test_trigger("dry", "EXPLODED", {"_id": "x"}), "ERROR", "400-14")
    check_code("an event the trigger does not watch is refused",
               conn.test_trigger("dry", "DELETED", {"_id": "x"}), "ERROR", "400-14")

    check_status("install an after trigger", conn.save_trigger("after_only", ["CREATED"], "dryrun"), "OK")
    check_code("an after trigger cannot be tested", conn.test_trigger("after_only", "CREATED", {"_id": "x"}),
               "ERROR", "400-14")
    drop_before(conn, "after_only")

    with user_conn(RUNNER) as runner:
        check_code("a RUN-level user may not test a trigger",
                   runner.test_trigger("dry", "CREATED", {"_id": "x"}), "FORBIDDEN", "403-1")
    with user_conn(MANAGER) as manager:
        check_status("a MANAGE-level user may",
                     manager.test_trigger("dry", "CREATED", {"_id": "dr5", "qty": 1}), "OK")
    drop_before(conn, "dry")


def history_rows(conn: Conn, **filters) -> list:
    response = conn.send({"type": "AGGREGATE", "project": PROJECT, "collection": "script_runs",
                          "pipeline": [{"type": "SORT", "field": "startedAt", "ascending": False}]})
    rows = response.get("results") or []
    for field, value in filters.items():
        rows = [row for row in rows if row.get(field) == value]
    return rows


def await_history(conn: Conn, timeout: float = 15.0, **filters) -> list:
    return await_latest(lambda: history_rows(conn, **filters), bool, timeout, 0.2)


def await_history_rows(conn: Conn, name: str, at_least: int) -> list:
    return await_latest(lambda: history_rows(conn, kind="TRIGGER", name=name),
                        lambda rows: len(rows) >= at_least, 30.0, 0.3)


def test_run_history(conn: Conn):
    section("Run history")
    check_status("install a procedure worth recording",
                 conn.save_procedure("historied",
                                     "import args from 'args';\n"
                                     "let total = args.n || 0;\n"
                                     "for (let i = 0; i < 50; i++) total += i;\n"
                                     "return total;"), "OK")
    check_status("call it", conn.send({"type": "CALL_PROCEDURE", "project": PROJECT,
                                       "name": "historied", "args": {"n": 41}}), "OK")

    rows = await_history(conn, kind="CALL_PROCEDURE", name="historied")
    check("a CALL_PROCEDURE row is recorded", len(rows) == 1, f"rows={rows!r}")
    if rows:
        row = rows[0]
        check("the row reports the outcome", row.get("outcome") == "OK", f"row={row!r}")
        check("the row names the caller", row.get("username") == ADMIN_USERNAME, f"row={row!r}")
        check("the row carries metrics",
              (row.get("metrics") or {}).get("instructions", 0) > 0, f"row={row!r}")
        check("the row records a duration", row.get("durationMs") is not None, f"row={row!r}")
        check("the row names the node that ran it", row.get("nodeId") == "local", f"row={row!r}")
        check("logs are omitted by default", row.get("logs") == [], f"row={row!r}")

    check_status("install an auditing trigger",
                 conn.save_trigger("audit_writes", ["CREATED", "UPDATED"], "auditor"), "OK")
    check_status("write a document so it fires", conn.save_doc({"_id": "histdoc1", "n": 1}), "OK")
    trigger_rows = await_history(conn, kind="TRIGGER", name="audit_writes", procedureName="auditor", outcome="OK")
    check("a TRIGGER row is recorded", len(trigger_rows) >= 1, f"rows={trigger_rows!r}")
    if trigger_rows:
        row = trigger_rows[0]
        check("the trigger row names the collection", row.get("collection") == COLL, f"row={row!r}")
        check("the trigger row names the event", row.get("event") in ("CREATED", "UPDATED"), f"row={row!r}")
        check("the trigger row names the definer", row.get("username") == ADMIN_USERNAME, f"row={row!r}")
        check("the trigger row counts its procedure's save and the read that answers it",
              (row.get("metrics") or {}).get("dbOperations") == 2, f"row={row!r}")

    history_before = len(history_rows(conn))
    check_status("install a trigger on the history collection itself",
                 conn.save_trigger("history_watcher", ["CREATED"], "auditor", coll="script_runs"), "ERROR")
    check("a trigger cannot even be installed on script_runs",
          len(history_rows(conn)) >= history_before, "the listing should be unaffected")

    check_code("a client may not write into script_runs",
               conn.send({"type": "SAVE", "project": PROJECT, "collection": "script_runs",
                          "document": {"_id": "forged", "outcome": "OK"}}), "ERROR", "400-1")


def test_run_history_failures(conn: Conn):
    section("Run history for failures")
    check_status("install a procedure that throws",
                 conn.save_procedure("history_boom", "throw new RangeError('history boom');"), "OK")
    conn.send({"type": "CALL_PROCEDURE", "project": PROJECT, "name": "history_boom"})

    rows = await_history(conn, kind="CALL_PROCEDURE", name="history_boom")
    check("a failed call is recorded", len(rows) == 1, f"rows={rows!r}")
    if rows:
        row = rows[0]
        check("the row reports the error outcome", row.get("outcome") == "ERROR", f"row={row!r}")
        check("the row names the error", row.get("errorName") == "RangeError", f"row={row!r}")
        check("the row carries the message", "history boom" in (row.get("errorMessage") or ""), f"row={row!r}")
        check("the row carries a stack", bool(row.get("stack")), f"row={row!r}")

    check_status("install a procedure whose message is shaped like a custom type",
                 conn.save_procedure("history_shaped", "throw new Error('#tag(fix)');"), "OK")
    conn.send({"type": "CALL_PROCEDURE", "project": PROJECT, "name": "history_shaped"})
    shaped = await_history(conn, kind="CALL_PROCEDURE", name="history_shaped")
    check("the custom-shaped failure is recorded", len(shaped) == 1, f"rows={shaped!r}")
    if shaped:
        check("its message is stored escaped", shaped[0].get("errorMessage") == "\\#tag(fix)",
              f"row={shaped[0]!r}")

    check_status("install a trigger owned by a user about to be deleted",
                 conn.send({"type": "CREATE_USER", "username": "ghostdefiner", "password": "password123",
                            "admin": True, "globalPermissions": [], "projectPermissions": {},
                            "collectionPermissions": {}}), "OK")
    with user_conn("ghostdefiner") as ghost:
        check_status("the ghost installs a trigger",
                     ghost.save_trigger("ghost_trigger", ["CREATED", "UPDATED"], "auditor"), "OK")
    check_status("delete the definer",
                 conn.send({"type": "DELETE_USER", "username": "ghostdefiner"}), "OK")
    ghost = trigger_entry(conn, COLL, "ghost_trigger")
    check("deleting the definer disables its trigger", ghost.get("enabled") is False, f"got {ghost}")
    check("with the reason", "no longer exists" in str(ghost.get("disabledReason")), f"got {ghost}")
    check_status("write a document", conn.save_doc({"_id": "ghostdoc", "n": 1}), "OK")
    check("the disabled trigger records no run",
          not await_latest(lambda: history_rows(conn, kind="TRIGGER", name="ghost_trigger"), bool, 2.0, 0.2),
          f"rows={history_rows(conn, kind='TRIGGER', name='ghost_trigger')!r}")
    check_status("remove the ghost trigger",
                 conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": COLL,
                            "name": "ghost_trigger"}), "OK")


def test_a_custom_shaped_history_row_survives_the_restart(conn: Conn):
    section("A custom-shaped run history row is still readable after a restart")
    rows = history_rows(conn, kind="CALL_PROCEDURE", name="history_shaped")
    check("the row is still listed after the restart", len(rows) == 1, f"rows={rows!r}")
    if rows:
        check("and reads back as the same plain string", rows[0].get("errorMessage") == "\\#tag(fix)",
              f"row={rows[0]!r}")


def fenced_collection_folder(work_dir: str) -> str:
    return os.path.join(work_dir, "db", PROJECT, FENCED_COLL)


def arrange_a_commit_interrupted_past_its_commit_point(conn: Conn, work_dir: str):
    section("A commit that cannot finish applying, then a kill with no drain")
    for coll in (RECOVERED_COLL, FENCED_COLL):
        check_status(f"create {coll}", conn.send(
            {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": coll}), "OK")
    check_status("install an after trigger on the recovered collection",
                 conn.save_trigger("audit_recovered", ["CREATED", "UPDATED"], "auditor", coll=RECOVERED_COLL), "OK")

    check_status("start a warm-up transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_status("buffer a save", conn.save_doc({"_id": "tx-warmup", "n": 1}, coll=RECOVERED_COLL), "OK")
    check_status("commit it", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    check("an ordinary transactional commit fires the trigger",
          await_doc(conn, "CREATED-tx-warmup").get("status") == "OK",
          "the fixture never fired, so the recovered commit below would prove nothing")

    check_status("start the transaction that will not finish", conn.send({"type": "START_TRANSACTION"}), "OK")
    check_status("buffer the audited save", conn.save_doc({"_id": "tx-recovered", "n": 1}, coll=RECOVERED_COLL), "OK")
    check_status("buffer a save into a second collection",
                 conn.save_doc({"_id": "tx-blocker", "n": 1}, coll=FENCED_COLL), "OK")
    bu.deny_access(fenced_collection_folder(work_dir))
    check_code("the commit fences past its commit point",
               conn.send({"type": "COMMIT_TRANSACTION"}), "ERROR", "500-33")


def test_a_recovered_commit_fires_its_triggers(conn: Conn):
    section("A commit finished by startup recovery fires its after triggers")
    check("recovery applied the interrupted commit",
          conn.find("tx-recovered", coll=RECOVERED_COLL).get("status") == "OK",
          f"got {conn.find('tx-recovered', coll=RECOVERED_COLL)}")
    check("including the op that could not apply before the kill",
          conn.find("tx-blocker", coll=FENCED_COLL).get("status") == "OK",
          f"got {conn.find('tx-blocker', coll=FENCED_COLL)}")

    row = await_doc(conn, "CREATED-tx-recovered", timeout=30.0)
    check("the recovered commit fired the after trigger the online commit would have",
          row.get("status") == "OK", f"got {row}")
    check("and reported the insert the original commit decided on, not an update",
          conn.find("UPDATED-tx-recovered", coll=AUDIT).get("status") != "OK",
          "the recovered commit re-derived CREATED/UPDATED from disk, where the document already existed")
    if row.get("status") == "OK":
        check("the row names the user whose transaction it was",
              row["document"].get("by") == ADMIN_USERNAME, f"got {row['document']}")


def test_an_unreadable_trigger_file_is_not_an_empty_one(conn: Conn, work_dir: str):
    section("A trigger file that cannot be read is not 'no triggers'")
    trigger_file = os.path.join(work_dir, "db", PROJECT, UNREADABLE_COLL, f"{UNREADABLE_COLL}-triggers.json")
    check("the trigger file survived the restart", os.path.isfile(trigger_file), trigger_file)
    with open(trigger_file, "rb") as fp:
        original = fp.read()
    check("and still names the trigger installed before it", b"audit_unreadable" in original, f"got {original!r}")

    bu.deny_access(trigger_file)
    try:
        refused = conn.save_doc({"_id": "ur1", "n": 1}, coll=UNREADABLE_COLL)
        check_code("a write is refused rather than quietly firing no triggers", refused, "ERROR", "500-7")
        check("and nothing was written", conn.find("ur1", coll=UNREADABLE_COLL).get("status") != "OK")
        check_code("saving a trigger is refused",
                   conn.save_trigger("audit_second", ["CREATED"], "auditor", coll=UNREADABLE_COLL), "ERROR", "500-29")
        check_code("deleting one is refused", conn.send(
            {"type": "DELETE_TRIGGER", "project": PROJECT, "collection": UNREADABLE_COLL,
             "name": "audit_unreadable"}), "ERROR", "500-30")
    finally:
        bu.restore_access(trigger_file, 0o644)

    with open(trigger_file, "rb") as fp:
        after = fp.read()
    check("neither DDL call erased the definitions it could not read", after == original,
          f"the file changed while it was unreadable: {after!r}")
    listed = conn.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": UNREADABLE_COLL})
    check("the trigger is still installed once the file can be read again",
          any(t.get("name") == "audit_unreadable" for t in (listed.get("triggers") or [])), f"got {listed}")
    check_status("and a write fires it again", conn.save_doc({"_id": "ur2", "n": 2}, coll=UNREADABLE_COLL), "OK")
    check("the audit row is back", await_doc(conn, "CREATED-ur2").get("status") == "OK")


def test_a_corrupt_trigger_file_is_not_an_empty_one(conn: Conn, work_dir: str):
    section("A trigger file that cannot be parsed is not 'no triggers' either")
    trigger_file = os.path.join(work_dir, "db", PROJECT, CORRUPT_COLL, f"{CORRUPT_COLL}-triggers.json")
    check("the trigger file survived the restart", os.path.isfile(trigger_file), trigger_file)
    with open(trigger_file, "rb") as fp:
        original = fp.read()
    check("and still names the trigger installed before it", b"audit_corrupt" in original, f"got {original!r}")

    with open(trigger_file, "wb") as fp:
        fp.write(b'{"triggers":[{"name":"audit_corrupt","events":["NOT_AN_EVENT"]}]}')
    try:
        refused = conn.save_doc({"_id": "co1", "n": 1}, coll=CORRUPT_COLL)
        check_code("a write is refused rather than quietly firing no triggers", refused, "ERROR", "500-7")
        check("and nothing was written", conn.find("co1", coll=CORRUPT_COLL).get("status") != "OK")
        check_code("listing the triggers answers an error instead of dropping the connection", conn.send(
            {"type": "LIST_TRIGGERS", "project": PROJECT, "collection": CORRUPT_COLL}), "ERROR", "500-52")
        check_code("saving a trigger is refused",
                   conn.save_trigger("audit_second", ["CREATED"], "auditor", coll=CORRUPT_COLL), "ERROR", "500-29")
        check_code("deleting one is refused", conn.send(
            {"type": "DELETE_TRIGGER", "project": PROJECT, "collection": CORRUPT_COLL,
             "name": "audit_corrupt"}), "ERROR", "500-30")
        with open(trigger_file, "rb") as fp:
            while_corrupt = fp.read()
        check("neither DDL call erased the definitions it could not parse",
              b"NOT_AN_EVENT" in while_corrupt,
              f"the file was rewritten from a list that could not be read: {while_corrupt!r}")
    finally:
        with open(trigger_file, "wb") as fp:
            fp.write(original)

    listed = conn.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": CORRUPT_COLL})
    check("the trigger is still installed once the file parses again",
          any(t.get("name") == "audit_corrupt" for t in (listed.get("triggers") or [])), f"got {listed}")
    check_status("and a write fires it again", conn.save_doc({"_id": "co2", "n": 2}, coll=CORRUPT_COLL), "OK")
    check("the audit row is back", await_doc(conn, "CREATED-co2").get("status") == "OK")


def test_an_unparseable_definition_is_answered_not_dropped(conn: Conn, work_dir: str):
    section("An unparseable definition is answered with an error, and the connection survives")
    procedures = os.path.join(work_dir, "db", PROJECT, ".procedures")
    torn = os.path.join(procedures, "torn_definition.json")
    with open(torn, "wb") as fp:
        fp.write(b'{"name":"torn_definition","source"')
    try:
        check_code("LIST_PROCEDURES answers", conn.send({"type": "LIST_PROCEDURES", "project": PROJECT}),
                   "ERROR", "500-51")
        check_code("CALL_PROCEDURE answers", conn.call("torn_definition"), "ERROR", "500-60")
        check_status("and the same connection still serves the next request", conn.send(
            {"type": "LIST_PROJECTS"}), "OK")
    finally:
        os.remove(torn)
    check_status("LIST_PROCEDURES works again once the file is gone", conn.send(
        {"type": "LIST_PROCEDURES", "project": PROJECT}), "OK")


def test_a_deleted_definition_stops_being_served(conn: Conn):
    section("A deleted procedure or schema stops applying immediately")
    coll = "definition_cache_coll"
    check_status("create the collection",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": coll}), "OK")

    check_status("save a procedure", conn.save_procedure("ghost_proc", "export default () => 1;"), "OK")
    check_status("the procedure runs", conn.call("ghost_proc"), "OK")
    check_status("delete the procedure",
                 conn.send({"type": "DELETE_PROCEDURE", "project": PROJECT, "name": "ghost_proc"}), "OK")
    after = conn.call("ghost_proc")
    check("a deleted procedure stops being callable at once", after.get("status") != "OK",
          f"got {after.get('status')}/{after.get('errorCode')}")

    schema = {"type": "object", "properties": {"n": {"type": "string"}}, "required": ["n"]}
    check_status("save a schema", conn.send({"type": "SAVE_SCHEMA", "project": PROJECT,
                                             "collection": coll, "schema": schema}), "OK")
    rejected = conn.save_doc({"_id": "s1", "n": 7}, coll=coll)
    check("the schema rejects a non-conforming write", rejected.get("status") != "OK",
          f"got {rejected.get('status')}/{rejected.get('errorCode')}")

    check_status("delete the schema", conn.send({"type": "DELETE_SCHEMA", "project": PROJECT,
                                                 "collection": coll}), "OK")
    check_status("a deleted schema stops rejecting writes at once",
                 conn.save_doc({"_id": "s2", "n": 7}, coll=coll), "OK")


def retries_scheduled(conn: Conn) -> int:
    return conn.send({"type": "GET_PROJECT_STATS"}).get("stats", {}).get("triggers", {}).get("retried", 0)


def arrange_a_pending_trigger_retry(conn: Conn):
    section("A trigger retry still waiting out its backoff")
    check_status("create a collection for it", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": RETRY_COLL}), "OK")
    check_status("install a procedure that always throws",
                 conn.save_procedure("shutdown_boom", "throw new Error('shutdown boom');"), "OK")
    check_status("point a trigger at it",
                 conn.save_trigger("shutdown_retry", ["CREATED", "UPDATED"], "shutdown_boom", coll=RETRY_COLL), "OK")

    before = retries_scheduled(conn)
    check_status("write a document so it fires", conn.save_doc({"_id": "sr1", "n": 1}, coll=RETRY_COLL), "OK")
    bu.wait_until(lambda: retries_scheduled(conn) > before, 30.0, 0.2)
    check("the failed run scheduled a retry", retries_scheduled(conn) > before,
          f"retried stayed at {before}, so nothing is pending and the timing below would prove nothing")
    pending = [run for run in trigger_runs(conn, "PENDING") if run.get("triggerName") == "shutdown_retry"]
    check(f"and the run is still pending, {LONG_RETRY_BACKOFF_MS}ms from its next attempt",
          len(pending) == 1, f"runs={pending!r}")


def test_shutdown_does_not_wait_out_its_budget(proc):
    section("Shutdown with a retry still pending")
    started = time.time()
    bu.stop_server(proc)
    elapsed = time.time() - started
    check("the server stopped well inside its shutdown budget", elapsed < SHUTDOWN_CEILING_SECONDS,
          f"took {elapsed:.1f}s of a {SHUTDOWN_BUDGET_MS}ms budget with a retry pending; a drain that waits"
          " for a retry that cannot come back takes the whole budget and abandons the background queue")


def test_a_run_left_pending_standalone_is_replayed_once_clustered(conn: Conn):
    section("A run left pending before clusterEnabled was switched on")
    dead = await_dead_lettered(conn, "shutdown_retry")
    check("startup recovery replayed it until it was dead-lettered", len(dead) == 1,
          f"runs={trigger_runs(conn)!r} - a run stamped with the standalone node id that the clustered node"
          " skips stays pending at its first attempt forever, and its write never gets its trigger")
    if dead:
        check("every configured attempt was spent", dead[0].get("attempts") == 3, f"entry={dead[0]!r}")


def test_concurrent_triggered_saves_fire_once_each(conn: Conn):
    section(f"{GROUPED_WRITERS} writers save concurrently through a before trigger and an after trigger")
    for coll in (GROUPED_COLL, GROUPED_AUDIT):
        check_status(f"create {coll}", conn.send({"type": "CREATE_COLLECTION", "project": PROJECT,
                                                  "collection": coll}), "OK")
    check_status("install the pass-through before trigger procedure",
                 conn.save_procedure("grouped_trigger", "export default (doc) => undefined;"), "OK")
    check_status("install the before trigger", conn.save_trigger("grouped_trigger", ["CREATED", "UPDATED"],
                                                                    "grouped_trigger", coll=GROUPED_COLL,
                                                                    timing="BEFORE"), "OK")
    check_status("install the audit procedure", conn.save_procedure(
        "grouped_auditor", "import db from 'db'; import args from 'args';"
                           " db.save(db.name, '" + GROUPED_AUDIT + "', { doc: args.id, event: args.event });"
                           " return 1;"), "OK")
    check_status("install the after trigger", conn.save_trigger("grouped_audit", ["CREATED", "UPDATED"],
                                                                "grouped_auditor", coll=GROUPED_COLL), "OK")
    answered = []
    lock = threading.Lock()

    def writer(number: int):
        with admin_conn() as own:
            for i in range(GROUPED_SAVES_EACH):
                response = own.save_doc({"_id": f"w{number}-{i}", "n": i}, coll=GROUPED_COLL)
                with lock:
                    answered.append(response.get("status"))

    threads = [threading.Thread(target=writer, args=(number,)) for number in range(GROUPED_WRITERS)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join(60)
    writes = GROUPED_WRITERS * GROUPED_SAVES_EACH
    check("every concurrent save was acknowledged", answered.count("OK") == writes,
          f"{answered.count('OK')} of {writes}")

    def audited():
        return conn.send({"type": "AGGREGATE", "project": PROJECT, "collection": GROUPED_AUDIT,
                          "pipeline": [{"type": "COUNT"}]})

    bu.wait_until(lambda: bu.count_of(audited()) == writes, timeout_s=60, interval_s=0.25)
    time.sleep(1.0)
    check("every write fired its trigger exactly once", bu.count_of(audited()) == writes,
          f"{bu.count_of(audited())} audit rows for {writes} writes")
    docs = conn.send({"type": "AGGREGATE", "project": PROJECT, "collection": GROUPED_AUDIT,
                      "pipeline": [{"type": "DISTINCT", "field": "doc"}, {"type": "COUNT"}]})
    check("one audit row per written document", bu.count_of(docs) == writes, f"got {docs}")
    bu.wait_until(lambda: not [run for run in trigger_runs(conn) if run.get("triggerName") == "grouped_audit"],
                  timeout_s=30, interval_s=0.25)
    left = [run for run in trigger_runs(conn) if run.get("triggerName") == "grouped_audit"]
    check("no trigger run is left behind", not left, f"left {left!r}")
    for name in ("grouped_audit", "grouped_trigger"):
        conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": GROUPED_COLL, "name": name})


def trigger_runs(conn: Conn, status: str | None = None) -> list:
    payload = {"type": "LIST_TRIGGER_RUNS"}
    if status:
        payload["status"] = status
    return conn.send(payload).get("runs") or []


def dead_lettered_for(conn: Conn, trigger_name: str) -> list:
    return [run for run in trigger_runs(conn, "DEAD_LETTERED") if run.get("triggerName") == trigger_name]


def await_dead_lettered(conn: Conn, trigger_name: str) -> list:
    return await_latest(lambda: dead_lettered_for(conn, trigger_name), bool, 30.0, 0.3)


def arrange_failing_trigger(conn: Conn, trigger: str, procedure: str, procedure_label: str, source: str,
                            events: list, doc_id: str, coll=COLL):
    drop_before(conn, "off_trigger")
    check_status(procedure_label, conn.save_procedure(procedure, source), "OK")
    check_status("point a trigger at it", conn.save_trigger(trigger, events, procedure, coll=coll), "OK")
    check_status("write a document so it fires", conn.save_doc({"_id": doc_id, "n": 1}, coll=coll), "OK")


def remove_failing_trigger(conn: Conn, trigger: str, label: str, coll=COLL):
    check_status(label, conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": coll,
                                   "name": trigger}), "OK")
    check_status("restore the vetoing before trigger for the next phase",
                 install_before(conn, "off_trigger", "offtrigger",
                              "export default (doc) => { throw new Error('always refuses'); };",
                              ["CREATED", "UPDATED"]), "OK")


def test_retry_and_dead_lettering(conn: Conn):
    section("Retry and dead-lettered runs")
    arrange_failing_trigger(conn, "retrying", "retry_boom", "install a trigger whose procedure always throws",
                            "throw new Error('retry boom');", ["CREATED", "UPDATED"], "retrydoc")

    dead = await_dead_lettered(conn, "retrying")
    check("the exhausted run is dead-lettered", len(dead) == 1, f"runs={dead!r}")

    attempts = await_history_rows(conn, "retrying", 2)
    check("every attempt is recorded", len(attempts) >= 2, f"rows={attempts!r}")
    check("the attempts are numbered",
          sorted({row.get("attempt") for row in attempts}) == [1, 2], f"rows={attempts!r}")
    check("the last attempt is recorded as a dead-lettered run",
          any(row.get("outcome") == "DEAD_LETTERED" for row in attempts), f"rows={attempts!r}")
    check("each attempt's durationMs is the script's own, without the retry bookkeeping",
          bool(attempts) and all(row.get("durationMs") == (row.get("metrics") or {}).get("durationMs")
                                 for row in attempts), f"rows={attempts!r}")

    if dead:
        entry = dead[0]
        check("the dead-lettered run names the trigger", entry.get("triggerName") == "retrying", f"entry={entry!r}")
        check("it carries the last error", "retry boom" in (entry.get("lastError") or ""), f"entry={entry!r}")
        check("it counts its attempts", entry.get("attempts") == 2, f"entry={entry!r}")
        check("it names the node holding it", entry.get("nodeId") == "local", f"entry={entry!r}")

        check_status("fix the procedure",
                     conn.save_procedure("retry_boom",
                                         "import db from 'db';\n"
                                         "db.save(db.name, '" + AUDIT + "', { _id: 'replayed', ok: true });\n"
                                         "return 'fixed';"), "OK")
        check_status("replay the dead-lettered run",
                     conn.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": entry.get("triggerRunId"),
                                "decision": "REPLAY"}), "OK")
        check("the replayed run applied its effects",
              await_doc(conn, "replayed") is not None, "the replay never wrote its document")
        check("and its dead-lettered run is gone", not dead_lettered_for(conn, "retrying"),
              f"runs={dead_lettered_for(conn, 'retrying')!r}")

    remove_failing_trigger(conn, "retrying", "remove the retrying trigger")


def test_same_named_triggers_in_one_transaction_dead_letter_their_own_run(conn: Conn):
    section("Same-named triggers on two collections keep their own run in one transaction")
    for coll in (TWIN_FAILING_COLL, TWIN_AUDITED_COLL):
        check_status(f"create {coll}", conn.send(
            {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": coll}), "OK")
    check_status("install a procedure that always throws",
                 conn.save_procedure("twin_boom", "throw new Error('twin boom');"), "OK")
    check_status("install a procedure that audits",
                 conn.save_procedure("twin_ok", "import db from 'db';"
                                     "db.save(db.name, '" + AUDIT + "', { _id: 'twin-ok' }); return 'ok';"), "OK")
    check_status("name the failing collection's trigger twin",
                 conn.save_trigger("twin", ["CREATED"], "twin_boom", coll=TWIN_FAILING_COLL), "OK")
    check_status("and the audited collection's trigger twin too",
                 conn.save_trigger("twin", ["CREATED"], "twin_ok", coll=TWIN_AUDITED_COLL), "OK")

    check_status("start a transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    for coll in (TWIN_FAILING_COLL, TWIN_AUDITED_COLL):
        check_status(f"write the same id into {coll}", conn.save_doc({"_id": "tw1", "n": 1}, coll=coll), "OK")
    check_status("commit", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")

    check("the audited collection's trigger ran", await_doc(conn, "twin-ok").get("status") == "OK")
    dead = await_dead_lettered(conn, "twin")
    check("exactly one twin run is dead-lettered", len(dead) == 1, f"runs={dead!r}")
    check("and it is the failing collection's run",
          [run.get("collection") for run in dead] == [TWIN_FAILING_COLL], f"runs={dead!r}")
    for coll in (TWIN_FAILING_COLL, TWIN_AUDITED_COLL):
        conn.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": coll, "name": "twin"})


def test_a_host_call_with_too_few_arguments_dead_letters(conn: Conn):
    section("A trigger whose script calls db with too few arguments is dead-lettered")
    arrange_failing_trigger(conn, "arity", "arity_boom",
                            "install a trigger whose procedure omits db.save's project argument",
                            "import db from 'db';\n"
                            "db.save('" + AUDIT + "', { _id: 'never' });", ["CREATED", "UPDATED"], "aritydoc")

    dead = await_dead_lettered(conn, "arity")
    check("the run is dead-lettered rather than left pending", len(dead) == 1, f"runs={dead!r}")
    if dead:
        entry = dead[0]
        check("it carries the TypeError that killed it", "TypeError" in (entry.get("lastError") or ""),
              f"entry={entry!r}")
        check("it counts its attempts", (entry.get("attempts") or 0) >= 1, f"entry={entry!r}")
        check_status("and it can be discarded like any other dead-lettered run",
                     conn.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": entry.get("triggerRunId"),
                                "decision": "DISCARD"}), "OK")
    check("no pending run is left behind",
          not [run for run in trigger_runs(conn, "PENDING") if run.get("triggerName") == "arity"],
          f"runs={trigger_runs(conn, 'PENDING')!r}")

    remove_failing_trigger(conn, "arity", "remove the arity trigger")


def test_a_retried_trigger_sees_its_original_fired_at(conn: Conn):
    section("A retried trigger sees the firedAt of its first attempt")
    arrange_failing_trigger(conn, "fired_at", "fired_boom",
                            "install a procedure that reports its firedAt in the error it throws",
                            "import args from 'args';\n"
                            "throw new Error('fired at ' + args.firedAt);", ["CREATED", "UPDATED"], "fireddoc")

    rows = await_history_rows(conn, "fired_at", 2)
    check("both attempts are recorded", len(rows) >= 2, f"rows={rows!r}")
    messages = {row.get("errorMessage") for row in rows}
    check("every attempt saw the same firedAt", len(messages) == 1 and None not in messages,
          f"messages={messages!r}; a retry used to be stamped with the time it was retried")

    for entry in dead_lettered_for(conn, "fired_at"):
        conn.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": entry.get("triggerRunId"), "decision": "DISCARD"})
    remove_failing_trigger(conn, "fired_at", "remove the fired_at trigger")


def test_a_dead_letter_with_a_custom_shaped_error_stays_readable(conn: Conn):
    section("A dead-lettered run whose error looks like a custom type stays readable")
    arrange_failing_trigger(conn, "shaped", "shaped_boom",
                            "install a trigger whose procedure throws an error named like a custom type",
                            "throw Object.assign(new Error('x)'), { name: '#abc(' });", ["CREATED", "UPDATED"],
                            "shapeddoc")

    dead = await_dead_lettered(conn, "shaped")
    check("the run is dead-lettered and still listed", len(dead) == 1, f"runs={dead!r}")
    if dead:
        entry = dead[0]
        check("its error is stored as plain text", entry.get("lastError") == "\\#abc(: x)", f"entry={entry!r}")
        check_status("listing every run still works",
                     conn.send({"type": "LIST_TRIGGER_RUNS"}), "OK")
        check_status("listing pending runs still works",
                     conn.send({"type": "LIST_TRIGGER_RUNS", "status": "PENDING"}), "OK")
        check_status("and it can be discarded like any other dead-lettered run",
                     conn.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": entry.get("triggerRunId"),
                                "decision": "DISCARD"}), "OK")
    check("its dead-lettered run is gone", not dead_lettered_for(conn, "shaped"),
          f"runs={dead_lettered_for(conn, 'shaped')!r}")

    remove_failing_trigger(conn, "shaped", "remove the shaped trigger")


def test_a_post_commit_error_applies_its_effects_once(conn: Conn):
    section("An error raised after the commit is not retried")
    arrange_failing_trigger(conn, "postcommitting", "post_commit",
                            "install a trigger that commits and then overruns its budget",
                            "import db from 'db';\n"
                            "const current = db.findById(db.name, '" + AUDIT + "', 'postcommit');\n"
                            "const runs = current === null ? 0 : current.runs;\n"
                            "db.save(db.name, '" + AUDIT + "', { _id: 'postcommit', runs: runs + 1 });\n"
                            "setInterval(() => { for (let i = 0; i < 20000; i++) { } }, 0);\n",
                            ["CREATED"], "postcommitdoc")
    applied = await_doc(conn, "postcommit")
    check("the committed effects landed", applied.get("status") == "OK", f"got {applied!r}")

    time.sleep(5.0)
    final = conn.find("postcommit", coll=AUDIT)
    runs = (final.get("document") or {}).get("runs")
    check("the effects were applied exactly once", runs == 1, f"runs={runs!r}")

    remove_failing_trigger(conn, "postcommitting", "remove the trigger")


def move_trigger_run_pages(work_dir: str, source: str, target: str) -> int:
    folder = os.path.join(work_dir, "db", "admin", "trigger_runs")
    pages = [name for name in os.listdir(folder) if name.endswith(source)]
    for name in pages:
        os.rename(os.path.join(folder, name), os.path.join(folder, name[:-len(source)] + target))
    return len(pages)


def test_trigger_runs_that_cannot_be_read_are_an_error(conn: Conn, work_dir: str):
    section("Trigger runs whose page file can't be read")
    arrange_failing_trigger(conn, "unread", "unread_boom", "install a trigger whose procedure always throws",
                            "throw new Error('unread boom');", ["CREATED"], "unreaddoc")
    dead = await_dead_lettered(conn, "unread")
    check("the run is dead-lettered", len(dead) == 1, f"runs={dead!r}")
    run_id = dead[0].get("triggerRunId") if dead else "none"
    discard = {"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": run_id, "decision": "DISCARD"}

    moved = move_trigger_run_pages(work_dir, ".dat", ".dat.aside")
    try:
        check("the page file was moved away", moved > 0, f"moved={moved}")
        check_code("listing answers 500-64, not an empty list",
                   conn.send({"type": "LIST_TRIGGER_RUNS"}), "ERROR", "500-64")
        check_code("resolving answers 500-65, not resolved:false", conn.send(discard), "ERROR", "500-65")
    finally:
        move_trigger_run_pages(work_dir, ".dat.aside", ".dat")

    check("the run is listed again once the file is back", len(dead_lettered_for(conn, "unread")) == 1)
    check_field("and can be discarded", conn.send(discard), "resolved", True)
    remove_failing_trigger(conn, "unread", "remove the trigger")


def test_a_replayed_dead_letter_gets_a_full_budget(conn: Conn):
    section("A replayed dead-lettered run starts its attempts over")
    arrange_failing_trigger(conn, "replaying", "replay_boom", "install a trigger whose procedure always throws",
                            "throw new Error('replay boom');", ["CREATED"], "replaydoc")

    dead = await_dead_lettered(conn, "replaying")
    check("the run is dead-lettered after its two attempts", len(dead) == 1, f"runs={dead!r}")

    if dead:
        before = len(history_rows(conn, kind="TRIGGER", name="replaying"))
        check_status("replay it without repairing the procedure",
                     conn.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": dead[0].get("triggerRunId"),
                                "decision": "REPLAY"}), "OK")

        rows = await_history_rows(conn, "replaying", before + 2)
        check("the replay is tried twice, not dead-lettered on its first failure",
              len(rows) >= before + 2, f"rows={len(rows)} before={before}")

    remove_failing_trigger(conn, "replaying", "remove the replaying trigger")


def test_trigger_run_operations(conn: Conn):
    section("LIST_TRIGGER_RUNS / RESOLVE_TRIGGER_RUN")
    check_status("listing works", conn.send({"type": "LIST_TRIGGER_RUNS"}), "OK")
    check_status("an explicit status filter is accepted",
                 conn.send({"type": "LIST_TRIGGER_RUNS", "status": "PENDING"}), "OK")
    check_code("an unknown status is rejected",
               conn.send({"type": "LIST_TRIGGER_RUNS", "status": "sideways"}), "ERROR", "400-1")
    check_code("and so is STAGED, which is never reported",
               conn.send({"type": "LIST_TRIGGER_RUNS", "status": "STAGED"}), "ERROR", "400-1")

    unknown = conn.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": "no-such-run", "decision": "DISCARD"})
    check_status("an unknown triggerRunId answers OK", unknown, "OK")
    check("… and reports it was not resolved", unknown.get("resolved") is False, f"got {unknown}")

    check_code("a blank triggerRunId is rejected", conn.send(
        {"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": "  ", "decision": "DISCARD"}), "ERROR", "400-1")
    check_code("a script execution's runId is not one", conn.send(
        {"type": "RESOLVE_TRIGGER_RUN", "runId": "abc", "decision": "DISCARD"}), "ERROR", "400-1")
    check_code("an unknown decision is rejected",
               conn.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": "abc", "decision": "maybe"}), "ERROR", "400-1")

    with user_conn(MANAGER) as manager:
        check_code("a script manager may not list trigger runs",
                   manager.send({"type": "LIST_TRIGGER_RUNS"}), "FORBIDDEN", "403-1")
        check_code("nor resolve one",
                   manager.send({"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": "abc", "decision": "DISCARD"}),
                   "FORBIDDEN", "403-1")


def test_stats(conn: Conn):
    section("Statistics")
    stats = conn.send({"type": "GET_PROJECT_STATS"})
    triggers = (stats.get("stats") or {}).get("triggers") or {}
    check("stats report the trigger counters", "fired" in triggers and "dropped" in triggers, f"got {stats}")
    check("triggers are reported as enabled", triggers.get("enabled") is True, f"got {triggers}")
    check("and at least one has fired", (triggers.get("fired") or 0) > 0, f"got {triggers}")
    check("retries and dead-lettered runs are counted",
          "retried" in triggers and "deadLettered" in triggers, f"got {triggers}")
    check("before triggers are counted too",
          (triggers.get("beforeReplaced") or 0) > 0 and (triggers.get("beforeRejected") or 0) > 0,
          f"got {triggers}")


def node_stats(conn: Conn) -> dict:
    return conn.send({"type": "GET_PROJECT_STATS"}).get("stats") or {}


def history_count(conn: Conn, name: str) -> int:
    response = conn.send({"type": "AGGREGATE", "project": PROJECT, "collection": "script_runs",
                          "pipeline": [bu.filter_step("name", "EQUALS", name), {"type": "COUNT"}]})
    return bu.count_of(response) or 0


def test_a_burst_of_runs_lands_in_history(conn: Conn):
    section("A burst of procedure calls lands in history in batches")
    check_status("install the burst procedure", conn.save_procedure("burst", "return 1;"), "OK")
    recorded_before = node_stats(conn).get("scripts", {}).get("historyRecorded", 0)
    for i in range(500):
        conn.call("burst")
    landed = await_latest(lambda: history_count(conn, "burst"), lambda count: count >= 500, 30.0, 0.3)
    check("every one of the 500 runs has a history row", landed == 500, f"rows={landed}")
    scripts = node_stats(conn).get("scripts", {})
    check("historyRecorded grew by the burst", scripts.get("historyRecorded", 0) - recorded_before >= 500,
          f"scripts={scripts}")
    check("historyQueued is reported", "historyQueued" in scripts, f"scripts={scripts}")


def install_counting_trigger(conn: Conn, coll: str, audit: str, name: str):
    for target in (coll, audit):
        check_status(f"create {target}", conn.send(
            {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": target}), "OK")
    check_status(f"install the {name} procedure", conn.save_procedure(
        name, "import db from 'db'; import args from 'args';"
              " db.save(db.name, '" + audit + "', { doc: args.id, event: args.event }); return 1;"), "OK")
    check_status(f"install the {name} document trigger",
                 conn.save_trigger(name, ["CREATED", "UPDATED"], name, coll=coll, mode="DOCUMENT"), "OK")


def audit_rows(conn: Conn, audit: str) -> int:
    return bu.count_of(conn.send({"type": "AGGREGATE", "project": PROJECT, "collection": audit,
                                  "pipeline": [{"type": "COUNT"}]})) or 0


def audited_documents(conn: Conn, audit: str) -> int:
    return bu.count_of(conn.send({"type": "AGGREGATE", "project": PROJECT, "collection": audit,
                                  "pipeline": [{"type": "DISTINCT", "field": "doc"},
                                                       {"type": "COUNT"}]})) or 0


def runs_of(conn: Conn, trigger: str) -> list:
    return [run for run in trigger_runs(conn) if run.get("triggerName") == trigger]


def check_fired_exactly_once(conn: Conn, audit: str, trigger: str, expected: int, timeout_s: float = 90.0):
    bu.wait_until(lambda: audit_rows(conn, audit) >= expected and not runs_of(conn, trigger),
                  timeout_s=timeout_s, interval_s=0.25)
    time.sleep(1.0)
    check(f"{expected} runs fired, none twice", audit_rows(conn, audit) == expected,
          f"{audit_rows(conn, audit)} audit rows for {expected} documents")
    check("one run per document", audited_documents(conn, audit) == expected,
          f"{audited_documents(conn, audit)} distinct documents audited")
    check("LIST_TRIGGER_RUNS drained", not runs_of(conn, trigger), f"left {runs_of(conn, trigger)!r}")
    dead = [run for run in trigger_runs(conn, "DEAD_LETTERED") if run.get("triggerName") == trigger]
    check("no run was dead-lettered", not dead, f"dead {dead!r}")


def bulk_of(prefix: str, count: int, coll: str) -> dict:
    return {"type": "BULK_SAVE", "project": PROJECT, "collection": coll,
            "documents": [{"_id": f"{prefix}{i}", "n": i} for i in range(count)]}


def test_a_triggered_bulk_save_fires_one_run_per_document(conn: Conn):
    section(f"A BULK_SAVE of {BULK_TRIGGERED_DOCS} documents into a document-mode trigger")
    install_counting_trigger(conn, BULK_TRIGGERED_COLL, BULK_AUDIT, "bulk_auditor")
    started = time.monotonic()
    check_status("the bulk save is acknowledged",
                 conn.send(bulk_of("b", BULK_TRIGGERED_DOCS, BULK_TRIGGERED_COLL)), "OK")
    elapsed = time.monotonic() - started
    check("staging its runs did not cost one forced write per document", elapsed < 10.0, f"took {elapsed:.1f}s")
    check_fired_exactly_once(conn, BULK_AUDIT, "bulk_auditor", BULK_TRIGGERED_DOCS)


def test_triggers_drain_while_their_definer_runs_procedures(conn: Conn):
    section(f"Triggers drain while their definer runs {BUSY_CALLERS} procedures concurrently")
    install_counting_trigger(conn, BUSY_TRIGGERED_COLL, BUSY_AUDIT, "busy_auditor")
    check_status("install the busy procedure", conn.save_procedure(
        "busy_loop", "let s = 0; for (let i = 0; i < 50000; i++) { s += i; } return s;"), "OK")
    stop = threading.Event()
    calls = []
    lock = threading.Lock()

    def caller():
        with admin_conn() as own:
            while not stop.is_set():
                status = own.call("busy_loop").get("status")
                with lock:
                    calls.append(status)

    callers = [threading.Thread(target=caller) for _ in range(BUSY_CALLERS)]
    for thread in callers:
        thread.start()
    try:
        time.sleep(0.5)
        check_status("the bulk save is acknowledged",
                     conn.send(bulk_of("busy", BUSY_TRIGGERED_DOCS, BUSY_TRIGGERED_COLL)), "OK")
        check_fired_exactly_once(conn, BUSY_AUDIT, "busy_auditor", BUSY_TRIGGERED_DOCS)
    finally:
        stop.set()
        for thread in callers:
            thread.join(60)
    check("the definer's procedures kept running meanwhile", calls.count("OK") > 0, f"{len(calls)} calls")


def arrange_a_triggered_commit_cut_by_a_kill(conn: Conn):
    section(f"A transaction commit with {TX_TRIGGERED_OPS} triggered ops, then a kill mid-drain")
    install_counting_trigger(conn, TX_TRIGGERED_COLL, TX_AUDIT, "tx_auditor")
    check_status("start the transaction", conn.send({"type": "START_TRANSACTION"}), "OK")
    for i in range(TX_TRIGGERED_OPS):
        response = conn.save_doc({"_id": f"t{i}", "n": i}, coll=TX_TRIGGERED_COLL)
        if response.get("status") != "OK":
            check_status(f"buffer save t{i}", response, "OK")
            break
    check_status("the commit is acknowledged", conn.send({"type": "COMMIT_TRANSACTION"}), "OK")
    print(f"  {len(runs_of(conn, 'tx_auditor'))} of {TX_TRIGGERED_OPS} runs still pending at the kill")


def test_a_triggered_commit_fires_exactly_once_across_a_restart(conn: Conn):
    section(f"The {TX_TRIGGERED_OPS} runs of the killed commit each fire exactly once")
    check_fired_exactly_once(conn, TX_AUDIT, "tx_auditor", TX_TRIGGERED_OPS)


def test_a_read_only_trigger_consumes_its_run(conn: Conn):
    section("A trigger that writes nothing consumes its run")
    pending_before = node_stats(conn).get("triggers", {}).get("recordedRunCount")
    check_status("install a read-only procedure", conn.save_procedure("only_reads", "return 'looked';"), "OK")
    check_status("install a read-only trigger", conn.save_trigger("read_only_watch", ["CREATED"], "only_reads"), "OK")
    check_status("write a document so it fires", conn.save_doc({"_id": "read-only-fired", "n": 1}), "OK")
    rows = await_history(conn, kind="TRIGGER", name="read_only_watch")
    check("the read-only run is recorded ok", bool(rows) and rows[0].get("outcome") == "OK", f"rows={rows!r}")
    pending_after = await_latest(lambda: node_stats(conn).get("triggers", {}).get("recordedRunCount"),
                                 lambda count: count == pending_before, 10.0, 0.2)
    check("recordedRunCount is back to its baseline", pending_after == pending_before,
          f"before={pending_before} after={pending_after}")
    check_status("remove the read-only trigger", conn.send({"type": "DELETE_TRIGGER", "project": PROJECT,
                                                            "collection": COLL, "name": "read_only_watch"}),
                 "OK")


def test_recorded_run_count_includes_the_dead_lettered(conn: Conn):
    section("recordedRunCount counts the recorded trigger runs without reading them")
    listed = len(trigger_runs(conn))
    pending = node_stats(conn).get("triggers", {}).get("recordedRunCount")
    check("recordedRunCount equals the listed runs", pending == listed, f"recordedRunCount={pending} listed={listed}")
    background = node_stats(conn).get("background", {})
    check("the background block reports pending and maintenance",
          "indexQueued" in background and "maintenanceQueued" in background, f"background={background}")


def test_the_history_size_cap_keeps_the_newest_rows(conn: Conn):
    section("scriptRunHistoryMaxRows keeps the newest rows")
    check_status("install the capped procedure", conn.save_procedure("capped", "return 2;"), "OK")
    for i in range(80):
        conn.call("capped")
    await_latest(lambda: history_count(conn, "capped"), lambda count: count >= 80, 30.0, 0.3)
    total = await_latest(lambda: len(history_rows(conn)), lambda count: count <= HISTORY_CAP, 15.0, 0.5)
    check(f"the sweep trims history to {HISTORY_CAP} rows", total <= HISTORY_CAP, f"rows={total}")
    newest = history_rows(conn)
    check("the rows kept are the newest", bool(newest) and newest[0].get("name") == "capped", f"rows={newest[:1]!r}")


def test_retention_empties_history(conn: Conn):
    section("A short retention empties history")
    remaining = await_latest(lambda: len(history_rows(conn)), lambda count: count == 0, 20.0, 0.5)
    check("every stale row is swept", remaining == 0, f"rows={remaining}")


def test_triggers_per_collection_are_capped(conn: Conn):
    section("A collection holds at most maxTriggersPerCollection triggers")
    check_status("create a collection to fill",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": CAP_COLL}), "OK")
    check_status("store a no-op procedure", conn.save_procedure("cap_noop", "return 1;"), "OK")
    saved = [conn.save_trigger(f"cap{i}", ["CREATED"], "cap_noop", coll=CAP_COLL).get("status")
             for i in range(MAX_TRIGGERS_PER_COLLECTION)]
    check("every trigger up to the cap is saved", saved == ["OK"] * MAX_TRIGGERS_PER_COLLECTION, f"statuses {saved}")
    check_code("one more -> 400-32", conn.save_trigger("capOver", ["CREATED"], "cap_noop", coll=CAP_COLL),
               "ERROR", "400-32")
    check_status("replacing an existing trigger is never refused",
                 conn.save_trigger("cap0", ["UPDATED"], "cap_noop", coll=CAP_COLL), "OK")
    check_status("drop the filled collection",
                 conn.send({"type": "DROP_COLLECTION", "project": PROJECT, "collection": CAP_COLL}), "OK")


def trigger_entry(conn: Conn, coll: str, name: str) -> dict:
    listed = conn.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": coll})
    return next((entry for entry in listed.get("triggers") or [] if entry.get("name") == name), {})


def set_revoked_definer_grants(admin: Conn, source_access: bool) -> dict:
    project_permissions = {PROJECT: "READ_WRITE"} if source_access else {}
    return admin.send({"type": "CHANGE_PERMISSIONS", "username": REVOKED_DEFINER,
                       "projectPermissions": project_permissions,
                       "collectionPermissions": {f"{PROJECT}|{AUDIT}": "READ_WRITE"},
                       "scriptPermissions": {PROJECT: "MANAGE"}})


def test_a_trigger_whose_definer_lost_collection_read_is_disabled():
    section("A trigger whose definer loses READ on its collection is skipped and disabled")
    with admin_conn() as admin:
        check_status("create the source collection",
                     admin.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": REVOKE_COLL}),
                     "OK")
        check_status("create a definer with MANAGE", admin.send({
            "type": "CREATE_USER", "username": REVOKED_DEFINER, "password": USER_PASSWORD, "admin": False,
            "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "MANAGE"}}), "OK")
        with user_conn(REVOKED_DEFINER) as definer:
            check_status("the definer stores an auditing procedure", definer.save_procedure(
                "revocable_audit", "import db from 'db'; import args from 'args';"
                " db.save(db.name, '" + AUDIT + "', { _id: 'revocable-' + args.id }); return 1;"), "OK")
            check_status("and binds a trigger to the source collection",
                         definer.save_trigger("revocable", ["CREATED"], "revocable_audit", coll=REVOKE_COLL), "OK")
        check_status("a write fires it", admin.save_doc({"_id": "r1"}, coll=REVOKE_COLL), "OK")
        check("while the definer holds READ the trigger runs", await_doc(admin, "revocable-r1").get("status") == "OK",
              "the audit row never appeared")
        check_status("narrow the definer to the audit collection only", set_revoked_definer_grants(admin, False),
                     "OK")
        check("the grant change itself disables the trigger, before any write fires it",
              trigger_entry(admin, REVOKE_COLL, "revocable").get("enabled") is False,
              f"got {trigger_entry(admin, REVOKE_COLL, 'revocable')}")
        check_status("another write", admin.save_doc({"_id": "r2"}, coll=REVOKE_COLL), "OK")
        disabled = bu.wait_until(lambda: trigger_entry(admin, REVOKE_COLL, "revocable").get("enabled") is False,
                                 10.0, 0.2)
        stored = trigger_entry(admin, REVOKE_COLL, "revocable")
        check("the trigger is disabled", disabled, f"got {stored}")
        check("with the reason recorded", f"READ on collection '{REVOKE_COLL}'" in str(stored.get("disabledReason")),
              f"got {stored}")
        check("the definer never received the document",
              await_absent(admin, "revocable-r2").get("status") == "NOT_FOUND", "the audit row for r2 was written")
        check_status("give the grant back", set_revoked_definer_grants(admin, True), "OK")
        check_status("a write after the re-grant", admin.save_doc({"_id": "r3"}, coll=REVOKE_COLL), "OK")
        check("re-granting alone does not revive the trigger",
              await_absent(admin, "revocable-r3").get("status") == "NOT_FOUND", "the audit row for r3 was written")
        check_status("the admin re-saves the trigger",
                     admin.save_trigger("revocable", ["CREATED"], "revocable_audit", coll=REVOKE_COLL), "OK")
        check("which re-enables it and clears the reason",
              trigger_entry(admin, REVOKE_COLL, "revocable").get("enabled") is True
              and "disabledReason" not in trigger_entry(admin, REVOKE_COLL, "revocable"),
              f"got {trigger_entry(admin, REVOKE_COLL, 'revocable')}")
        check_status("a write after the re-save", admin.save_doc({"_id": "r4"}, coll=REVOKE_COLL), "OK")
        check("fires again", await_doc(admin, "revocable-r4").get("status") == "OK", "the audit row never appeared")
        admin.send({"type": "DROP_COLLECTION", "project": PROJECT, "collection": REVOKE_COLL})
        admin.send({"type": "DELETE_USER", "username": REVOKED_DEFINER})


def occupy_both_trigger_workers(conn: Conn, tag: str):
    for n in (1, 2):
        check_status(f"occupy trigger worker {n}", conn.save_doc({"_id": f"{tag}-{n}"}, coll=FIRST_RUN_BLOCK_COLL),
                     "OK")
    time.sleep(0.3)


def test_a_first_run_delivers_the_document_as_it_is_when_it_runs(conn: Conn):
    section("A trigger's first run reads the document when it runs, not when it fired")
    for coll in (FIRST_RUN_COLL, FIRST_RUN_BLOCK_COLL):
        check_status(f"create {coll}",
                     conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": coll}), "OK")
    check_status("a procedure that holds its trigger worker", conn.save_procedure(
        "first_run_blocker", "return new Promise(done => setTimeout(() => done(1), 2500));"), "OK")
    check_status("a procedure that records the value it was handed", conn.save_procedure(
        "first_run_audit", "import db from 'db'; import args from 'args';"
        " db.save(db.name, '" + AUDIT + "', { _id: 'first-' + args.id + '-' + args.document.v }); return 1;"), "OK")
    check_status("the blocking trigger",
                 conn.save_trigger("first_run_blocker", ["CREATED"], "first_run_blocker", coll=FIRST_RUN_BLOCK_COLL),
                 "OK")
    check_status("the recording trigger", conn.save_trigger(
        "first_run_audit", ["CREATED", "UPDATED"], "first_run_audit", coll=FIRST_RUN_COLL), "OK")

    occupy_both_trigger_workers(conn, "coalesce")
    check_status("save v1", conn.save_doc({"_id": "q", "v": 1}, coll=FIRST_RUN_COLL), "OK")
    check_status("save v2 while v1's run still waits", conn.save_doc({"_id": "q", "v": 2}, coll=FIRST_RUN_COLL),
                 "OK")
    check("the runs deliver the latest version", await_doc(conn, "first-q-2").get("status") == "OK",
          "no run saw v2")
    runs = await_history_rows(conn, "first_run_audit", 2)
    check("both writes still get their own run", len(runs) >= 2, f"rows={runs!r}")
    check("no run saw the superseded version", conn.find("first-q-1", coll=AUDIT).get("status") == "NOT_FOUND",
          "a queued run delivered the value it fired with")

    occupy_both_trigger_workers(conn, "gone")
    check_status("save a document", conn.save_doc({"_id": "gone", "v": 1}, coll=FIRST_RUN_COLL), "OK")
    check_status("delete it before its run starts",
                 conn.send({"type": "DELETE", "project": PROJECT, "collection": FIRST_RUN_COLL, "_id": "gone"}),
                 "OK")
    skipped = await_latest(lambda: [row for row in history_rows(conn, kind="TRIGGER", name="first_run_audit")
                                    if row.get("outcome") == "SKIPPED"], bool, 15.0, 0.2)
    check("the run for a document that no longer exists is skipped",
          any("no longer exist" in str(row.get("errorMessage")) for row in skipped), f"rows={skipped!r}")
    check("and nothing was delivered", await_absent(conn, "first-gone-1").get("status") == "NOT_FOUND",
          "the deleted document reached the trigger")


def test_dropping_a_collection_discards_its_dead_lettered_runs(conn: Conn):
    section("Dropping a collection discards its pending and dead-lettered trigger runs")
    check_status("create a collection whose runs will die",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": DROPPED_RUNS_COLL}),
                 "OK")
    arrange_failing_trigger(conn, "dropping", "dropping_boom", "install a trigger whose procedure always throws",
                            "throw new Error('dropping boom');", ["CREATED"], "dropped-doc", coll=DROPPED_RUNS_COLL)
    check("the run is dead-lettered", len(await_dead_lettered(conn, "dropping")) == 1,
          f"runs={dead_lettered_for(conn, 'dropping')!r}")
    check_status("drop the collection",
                 conn.send({"type": "DROP_COLLECTION", "project": PROJECT, "collection": DROPPED_RUNS_COLL}),
                 "OK")
    check("its dead-lettered run is gone with it", not dead_lettered_for(conn, "dropping"),
          f"runs={dead_lettered_for(conn, 'dropping')!r}")
    check_status("re-create a collection of the same name",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": DROPPED_RUNS_COLL}),
                 "OK")
    check("which inherits no run of the dropped one", not dead_lettered_for(conn, "dropping"),
          f"runs={dead_lettered_for(conn, 'dropping')!r}")
    remove_failing_trigger(conn, "dropping", "remove the dropping trigger", coll=DROPPED_RUNS_COLL)


def test_cascade_deletes(conn: Conn, work_dir: str):
    section("Cascade deletes")
    data_folder = os.path.join(work_dir, "db")
    check_status("create a throwaway collection",
                 conn.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": "throwaway"}), "OK")
    check_status("install a trigger on it",
                 conn.save_trigger("temp", ["CREATED"], "auditor", coll="throwaway"), "OK")
    trigger_file = os.path.join(data_folder, PROJECT, "throwaway", "throwaway-triggers.json")
    check("the trigger file exists", os.path.isfile(trigger_file), trigger_file)
    check_status("drop the collection",
                 conn.send({"type": "DROP_COLLECTION", "project": PROJECT, "collection": "throwaway"}), "OK")
    check("dropping the collection took the trigger file", not os.path.exists(trigger_file), trigger_file)

    check_status("create a throwaway project",
                 conn.send({"type": "CREATE_PROJECT", "project": "proc_drop_project"}), "OK")
    check_status("install a procedure in it",
                 conn.save_procedure("doomed", "return 1;", project="proc_drop_project"), "OK")
    procedures = os.path.join(data_folder, "proc_drop_project", ".procedures")
    check("its procedures directory exists", os.path.isdir(procedures), procedures)
    check_status("drop the project",
                 conn.send({"type": "DROP_PROJECT", "project": "proc_drop_project"}), "OK")
    check("dropping the project took the procedures directory", not os.path.exists(procedures), procedures)
    check_status("re-create the project",
                 conn.send({"type": "CREATE_PROJECT", "project": "proc_drop_project"}), "OK")
    check_code("the old procedure is gone", conn.call("doomed", project="proc_drop_project"), "NOT_FOUND", "404-8")
    check_status("a new procedure of the same name",
                 conn.save_procedure("doomed", "return 99;", project="proc_drop_project"), "OK")
    check_result("runs the new body", conn.call("doomed", project="proc_drop_project"), 99)


def dead_lettered_of(conn: Conn, trigger_name: str, project: str) -> list:
    return [run for run in trigger_runs(conn, "DEAD_LETTERED")
            if run.get("triggerName") == trigger_name and run.get("project") == project]


def cap_log_lines(log_path: str) -> int:
    with open(log_path, encoding="utf-8", errors="replace") as log:
        lines = sum(1 for line in log if f"Project '{CAP_PROJECT}' holds" in line
                    and "maxDeadLetteredRunsPerProject" in line)
    return lines


def test_dead_letter_cap_drops_oldest(conn: Conn, log_path: str):
    section(f"maxDeadLetteredRunsPerProject={DEAD_LETTER_CAP} keeps the newest dead-lettered runs of a project")
    conn.send({"type": "DROP_PROJECT", "project": CAP_PROJECT})
    check_status("create the capped project", conn.send({"type": "CREATE_PROJECT", "project": CAP_PROJECT}), "OK")
    check_status("create its collection", conn.send(
        {"type": "CREATE_COLLECTION", "project": CAP_PROJECT, "collection": CAP_RUNS_COLL}), "OK")
    check_status("a procedure that always throws",
                 conn.save_procedure("cap_boom", "throw new Error('cap boom');", project=CAP_PROJECT), "OK")
    check_status("a trigger running it", conn.save_trigger("capping", ["CREATED"], "cap_boom", coll=CAP_RUNS_COLL,
                                                           project=CAP_PROJECT), "OK")
    died = []
    for index in range(CAPPED_DEAD_LETTERED):
        check_status(f"write {index} fires the failing trigger", conn.save_doc({"_id": f"cap{index}"},
                                                                               coll=CAP_RUNS_COLL, project=CAP_PROJECT),
                     "OK")
        fresh = await_latest(lambda: [run.get("triggerRunId") for run in dead_lettered_of(conn, "capping", CAP_PROJECT)
                                      if run.get("triggerRunId") not in died], bool, 30.0, 0.2)
        check(f"write {index} is dead-lettered", len(fresh) == 1, f"new dead-lettered runs {fresh!r}")
        died.extend(fresh)
    named = bu.wait_until(lambda: all(f"triggerRunId={run_id}" in bu.read_log(log_path) for run_id in died), 15.0, 0.2)
    check("the log names every dead-lettered run by its triggerRunId", bool(named), f"died={died!r}")
    newest = sorted(died[-DEAD_LETTER_CAP:])
    kept = await_latest(lambda: sorted(run.get("triggerRunId") for run in dead_lettered_of(conn, "capping", CAP_PROJECT)),
                        lambda runs: runs == newest, 10.0, 0.2)
    check(f"only the newest {DEAD_LETTER_CAP} dead-lettered runs are kept", kept == newest,
          f"kept={kept!r} died in order={died!r}")
    check("the cap is logged once for the episode", cap_log_lines(log_path) == 1,
          f"{cap_log_lines(log_path)} cap lines in the log")
    listed = len(trigger_runs(conn))
    pending = node_stats(conn).get("triggers", {}).get("recordedRunCount")
    check("recordedRunCount still counts every kept run", pending == listed, f"recordedRunCount={pending} listed={listed}")
    check_status("drop the capped project", conn.send({"type": "DROP_PROJECT", "project": CAP_PROJECT}), "OK")


def exhausted_counts(log_path: str) -> list:
    counts = []
    with open(log_path, encoding="utf-8", errors="replace") as log:
        for line in log:
            marker = " trigger run(s) exhausted their attempts"
            if marker in line:
                head = line.split(marker)[0].split()
                if head and head[-1].isdigit():
                    counts.append(int(head[-1]))
    return counts


def arrange_many_dead_lettered_runs(conn: Conn):
    section(f"{MANY_DEAD_LETTERED} dead-lettered runs")
    check_status("create the collection", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": MANY_DEAD_COLL}), "OK")
    check_status("a procedure that always throws", conn.save_procedure("many_boom", "throw new Error('many');"), "OK")
    check_status("a trigger running it", conn.save_trigger("many_dead", ["CREATED"], "many_boom",
                                                           coll=MANY_DEAD_COLL), "OK")
    check_status(f"one BULK_SAVE fires {MANY_DEAD_LETTERED} runs", conn.send(bulk_of("many", MANY_DEAD_LETTERED,
                                                                              MANY_DEAD_COLL)), "OK")
    dead = await_latest(lambda: len(dead_lettered_of(conn, "many_dead", PROJECT)), lambda count: count >= MANY_DEAD_LETTERED,
                        180.0, 1.0)
    check(f"all {MANY_DEAD_LETTERED} runs are dead-lettered", dead == MANY_DEAD_LETTERED, f"dead={dead}")
    recorded = await_latest(lambda: history_count(conn, "many_dead"), lambda count: count >= MANY_DEAD_LETTERED,
                            60.0, 0.5)
    check("every attempt reached the run history", recorded == MANY_DEAD_LETTERED, f"history rows={recorded}")
    return recorded


def test_sweep_with_many_dead_lettered_runs_is_cheap(conn: Conn, log_path: str, history_before: int):
    section("With many dead-lettered runs, startup, dead-lettering and the sweep keep working from the run index")
    check("every dead-lettered run survived the restart", len(dead_lettered_of(conn, "many_dead", PROJECT)) == MANY_DEAD_LETTERED,
          f"dead={len(dead_lettered_of(conn, 'many_dead', PROJECT))}")
    check("startup replayed no dead-lettered run", history_count(conn, "many_dead") == history_before,
          f"history {history_before} -> {history_count(conn, 'many_dead')}")
    listed = len(trigger_runs(conn))
    pending = node_stats(conn).get("triggers", {}).get("recordedRunCount")
    check("recordedRunCount equals the listed runs", pending == listed, f"recordedRunCount={pending} listed={listed}")
    check_status("one more failing write", conn.save_doc({"_id": "many-extra"}, coll=MANY_DEAD_COLL), "OK")
    extra = await_latest(lambda: len(dead_lettered_of(conn, "many_dead", PROJECT)),
                         lambda count: count > MANY_DEAD_LETTERED, 30.0, 0.3)
    check("it is dead-lettered beside the others", extra == MANY_DEAD_LETTERED + 1, f"dead={extra}")
    at_start = len(exhausted_counts(log_path))
    swept = bu.wait_until(lambda: len(exhausted_counts(log_path)) > at_start, SWEEP_WAIT_S, 1.0)
    check("the periodic sweep inspected the dead-lettered runs", bool(swept), f"counts={exhausted_counts(log_path)!r}")
    check("and counted every one of them", exhausted_counts(log_path)[-1:] >= [MANY_DEAD_LETTERED + 1],
          f"counts={exhausted_counts(log_path)!r}")
    check("the sweep removed none of them (retention and cap not reached)",
          len(dead_lettered_of(conn, "many_dead", PROJECT)) == MANY_DEAD_LETTERED + 1,
          f"dead={len(dead_lettered_of(conn, 'many_dead', PROJECT))}")
    check_status("drop the collection", conn.send(
        {"type": "DROP_COLLECTION", "project": PROJECT, "collection": MANY_DEAD_COLL}), "OK")
    check("its dead-lettered runs went with it", not dead_lettered_of(conn, "many_dead", PROJECT),
          f"dead={len(dead_lettered_of(conn, 'many_dead', PROJECT))}")


def test_triggers_fire_with_the_shipped_defaults(conn: Conn):
    section("Triggers fire with the shipped defaults (no triggersEnabled line)")
    check_status("create the collection", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": DEFAULTS_COLL}), "OK")
    check_status("an auditing procedure", conn.save_procedure(
        "default_audit", "import db from 'db'; import args from 'args';\n"
                         "db.save(db.name, '" + AUDIT + "', { _id: 'default-' + args.id }); return 'ok';"), "OK")
    check_status("a stamping before trigger", conn.save_procedure(
        "default_stamp", "export default (doc) => ({ ...doc, stamped: true });"), "OK")
    check_status("an after trigger", conn.save_trigger("default_after", ["CREATED"], "default_audit",
                                                       coll=DEFAULTS_COLL), "OK")
    check_status("a before trigger", conn.save_trigger("default_before", ["CREATED"], "default_stamp",
                                                       coll=DEFAULTS_COLL, timing="BEFORE"), "OK")
    check_status("a write", conn.save_doc({"_id": "d1"}, coll=DEFAULTS_COLL), "OK")
    stored = conn.find("d1", coll=DEFAULTS_COLL).get("document") or {}
    check("the before trigger ran", stored.get("stamped") is True, f"got {stored}")
    check("the after trigger fired", await_doc(conn, "default-d1") is not None, "no audit row")
    triggers = ((conn.send({"type": "GET_PROJECT_STATS"}).get("stats") or {}).get("triggers") or {})
    check("stats report triggers as enabled", triggers.get("enabled") is True, f"got {triggers}")


def listed_timeouts(conn: Conn, coll: str) -> dict:
    listed = conn.send({"type": "LIST_TRIGGERS", "project": PROJECT, "collection": coll})
    return {entry.get("name"): entry.get("timeoutMs", "absent") for entry in listed.get("triggers") or []}


def drop_trigger(conn: Conn, name: str, coll: str):
    check_status(f"drop {name}", conn.send({"type": "DELETE_TRIGGER", "project": PROJECT,
                                            "collection": coll, "name": name}), "OK")


def test_a_trigger_timeout_outlives_trigger_timeout_ms(conn: Conn):
    section(f"A trigger's timeoutMs outlives triggerTimeoutMs ({SHORT_TRIGGER_TIMEOUT_MS} ms)")
    check_status("create the collection", conn.send(
        {"type": "CREATE_COLLECTION", "project": PROJECT, "collection": SLOW_COLL}), "OK")
    check_status("a procedure that waits a second, then writes", conn.save_procedure(
        "slow_audit", "import db from 'db'; import args from 'args';\n"
                      "await new Promise(done => setTimeout(done, 1000));\n"
                      "db.save(db.name, '" + AUDIT + "', { _id: 'slow-' + args.id }); return 'ok';"), "OK")
    check_status("a trigger with timeoutMs 3000", conn.save_trigger("slow_long", ["CREATED"], "slow_audit",
                                                                    coll=SLOW_COLL, timeoutMs=3000), "OK")
    timeouts = listed_timeouts(conn, SLOW_COLL)
    check("LIST_TRIGGERS shows timeoutMs", timeouts == {"slow_long": 3000}, f"got {timeouts}")
    check_status("a write", conn.save_doc({"_id": "s1"}, coll=SLOW_COLL), "OK")
    check("the long run completes and writes its audit row", await_doc(conn, "slow-s1") is not None, "no audit row")
    drop_trigger(conn, "slow_long", SLOW_COLL)
    check_status("the same trigger without timeoutMs", conn.save_trigger("slow_short", ["CREATED"], "slow_audit",
                                                                         coll=SLOW_COLL), "OK")
    timeouts = listed_timeouts(conn, SLOW_COLL)
    check("LIST_TRIGGERS leaves timeoutMs out when it was not set", timeouts == {"slow_short": "absent"},
          f"got {timeouts}")
    check_status("another write", conn.save_doc({"_id": "s2"}, coll=SLOW_COLL), "OK")
    dead = await_dead_lettered(conn, "slow_short")
    check("the short run is retried and dead-lettered", len(dead) == 1, f"runs={dead!r}")
    check("it wrote nothing", conn.find("slow-s2", coll=AUDIT).get("status") != "OK")
    for run in dead:
        check_status("discard the dead-lettered run", conn.send(
            {"type": "RESOLVE_TRIGGER_RUN", "triggerRunId": run.get("triggerRunId"), "decision": "DISCARD"}), "OK")
    drop_trigger(conn, "slow_short", SLOW_COLL)


def test_trigger_timeout_refusals(conn: Conn):
    section("timeoutMs refusals")
    check_code("a negative timeoutMs is 400-14", conn.save_trigger("bad_timeout", ["CREATED"], "slow_audit",
                                                                    coll=SLOW_COLL, timeoutMs=-1), "ERROR", "400-14")
    above = conn.save_trigger("bad_timeout", ["CREATED"], "slow_audit", coll=SLOW_COLL,
                              timeoutMs=TRIGGER_CEILING_MS + 1)
    check_code("one above triggerMaxTimeoutMs is 400-14", above, "ERROR", "400-14")
    message = above.get("message") or ""
    check("and names the ceiling", f"triggerMaxTimeoutMs ({TRIGGER_CEILING_MS} ms)" in message, message)
    check_status("the ceiling itself is accepted", conn.save_trigger(
        "ceiling_timeout", ["CREATED"], "slow_audit", coll=SLOW_COLL, timeoutMs=TRIGGER_CEILING_MS), "OK")
    drop_trigger(conn, "ceiling_timeout", SLOW_COLL)
    check_code("any timeoutMs on a before trigger is 400-14", conn.save_trigger(
        "bad_before", ["CREATED"], "default_stamp", coll=SLOW_COLL, timing="BEFORE", timeoutMs=1000),
        "ERROR", "400-14")


def test_switches_off(conn: Conn):
    section("Master switches off")
    check_code("scriptsEnabled=false refuses a call", conn.call("greet"), "FORBIDDEN", "403-2")
    check_code("and a save", conn.save_procedure("valid_name", "return 1;"), "FORBIDDEN", "403-2")
    check_status("trigger DDL still works", conn.send(
        {"type": "LIST_TRIGGERS", "project": PROJECT, "collection": COLL}), "OK")
    check_status("a write still succeeds", conn.save_doc({"_id": "quiet", "n": 1}), "OK")
    quiet = await_absent(conn, "UPDATED-quiet")
    check("triggersEnabled=false fires nothing", quiet.get("status") != "OK", f"got {quiet}")
    check_status("a write guarded by a vetoing before trigger still succeeds",
                 conn.save_doc({"_id": "off1", "qty": 1}), "OK")
    check("the write landed", conn.find("off1").get("status") == "OK")
    check_code("TEST_TRIGGER is refused with scripts off",
               conn.test_trigger("off_trigger", "CREATED", {"_id": "x"}), "FORBIDDEN", "403-2")
    stats = conn.send({"type": "GET_PROJECT_STATS"})
    triggers = (stats.get("stats") or {}).get("triggers") or {}
    check("stats report triggers as disabled", triggers.get("enabled") is False, f"got {triggers}")
    check("stats report the before trigger counters",
          "beforeApplied" in triggers and "beforeRejected" in triggers, f"got {triggers}")


def test_shared_modules(conn: Conn):
    shared.test_admins_share_modules_with_projects(conn, PROJECT, OTHER_PROJECT)
    shared.test_shared_module_rules(conn, PROJECT)
    shared.install_show_total(conn, PROJECT)
    shared.test_who_can_change_and_list(user_conn, PROJECT, RUNNER, MANAGER, WRITER)
    shared.test_triggers_import_shared_modules(conn, await_doc, PROJECT, AUDIT)
    shared.test_dropping_a_project_unshares_it(conn, "proc_shared_scratch")
    shared.test_deleting_a_module_breaks_its_importers(conn)
    shared.test_the_module_count_is_capped(conn)


def test_resources(conn: Conn, echo: resources.EchoServer, log_path: str):
    resources.test_configs_and_secrets_are_saved_and_listed(conn, Conn.authenticated, PROJECT)
    resources.test_a_procedure_reads_configs_and_secrets(conn, PROJECT)
    resources.test_a_trigger_reads_them(conn, await_doc, PROJECT, AUDIT)
    resources.test_a_schedule_reads_them(conn, await_doc, PROJECT, AUDIT)
    resources.test_an_entrypoint_reads_them(conn, hu.HttpTarget(HOST, HTTP_PORT), PROJECT)
    resources.test_a_logged_secret_is_masked(conn, await_history, PROJECT)
    resources.test_kind_change_delete_and_cap(conn, PROJECT, "proc_resource_scratch")
    resources.test_a_service_keeps_its_connection_between_calls(conn, echo, PROJECT)
    resources.test_a_re_save_restarts_the_service(conn, echo, PROJECT)
    resources.test_a_runaway_call_fails_the_instance_and_the_next_call_restarts_it(conn, echo, PROJECT)
    resources.test_a_deleted_service_stops(conn, echo, history_rows, PROJECT, log_path)
    resources.test_the_node_caps_its_services(conn, PROJECT)
    resources.test_a_project_caps_its_own_services(conn, PROJECT, "proc_quota_scratch")


def main():
    bu.banner("Procedures & triggers test suite")

    bu.require_jar()
    if bu.port_open():
        print(f"port {PORT} is already in use", file=sys.stderr)
        sys.exit(1)

    work_dir = tempfile.mkdtemp(prefix="mpp-proc-test-")
    log_path = os.path.join(work_dir, "server.out")
    proc = None
    try:
        print(f"work dir: {work_dir}")
        write_config(work_dir, scripts_enabled=True, triggers_enabled=True, maxSharedModules=shared.CAP)
        proc = bu.start_server(work_dir, log_path)

        with admin_conn() as conn:
            setup_data(conn)
            test_procedure_lifecycle(conn)
            test_procedure_validation(conn)
            test_procedure_name_case_collision(conn)
        test_permissions()
        test_procedure_source_requires_manage()
        with admin_conn() as conn:
            test_triggers(conn)
            test_a_transaction_reports_only_its_net_effect(conn)
            install_the_trigger_whose_file_will_break(conn)
            test_trigger_validation(conn)
            test_before_triggers(conn)
            test_before_trigger_preserves_custom_spelling(conn)
            test_a_before_trigger_getter_is_stored_like_db_save_stores_it(conn)
            test_before_trigger_veto(conn)
            test_before_trigger_contract(conn)
            test_before_trigger_sees_the_same_id_in_and_out_of_a_transaction(conn)
            test_before_trigger_schema_recheck(conn)
            test_before_trigger_replacement_depth(conn)
            test_before_trigger_on_delete(conn)
            test_before_trigger_on_conditional_save(conn)
            test_before_trigger_bulk_save(conn)
            test_refused_bulk_insert_runs_no_trigger(conn)
            test_before_trigger_bulk_save_in_a_transaction(conn)
            test_before_trigger_chaining(conn)
            test_before_trigger_sandbox(conn)
            test_before_trigger_no_db(conn)
            test_a_before_trigger_does_not_change_the_scripts_suppressed_error(conn)
            test_before_trigger_in_transaction(conn)
            test_before_trigger_that_shrinks_an_oversized_document(conn)
            test_before_trigger_validation(conn)
            test_concurrent_triggered_saves_fire_once_each(conn)
            test_dry_run(conn)
            test_result_cap(conn)
        test_definer_rights()
        test_a_procedure_bound_by_another_definer_is_protected()
        test_a_client_cannot_forge_a_definer()
        test_a_manager_cannot_change_a_trigger_defined_by_someone_else()
        test_a_trigger_whose_definer_lost_collection_read_is_disabled()
        with admin_conn() as conn:
            test_procedure_imports(conn)
            test_trigger_imports(conn)
            test_trigger_import_failure(conn)
            test_trigger_failure_logs_a_stack(conn, log_path)
            test_run_history(conn)
            test_run_history_failures(conn)
            test_trigger_run_operations(conn)
            test_batch_mode(conn)
            test_batch_deleted_trigger_fires_once_per_transaction(conn)
            test_deleted_trigger_fires_per_document_of_a_conditional_delete(conn)
            test_updated_trigger_fires_per_document_of_a_conditional_save(conn)
            test_a_refused_insert_fires_nothing(conn)
            test_cascade(conn)
            test_triggers_per_collection_are_capped(conn)
            test_a_first_run_delivers_the_document_as_it_is_when_it_runs(conn)
            test_stats(conn)
            test_a_burst_of_runs_lands_in_history(conn)
            test_a_triggered_bulk_save_fires_one_run_per_document(conn)
            test_triggers_drain_while_their_definer_runs_procedures(conn)
            test_a_read_only_trigger_consumes_its_run(conn)
            test_storage_placement(work_dir)
            test_cascade_deletes(conn, work_dir)
            test_before_trigger_definer_is_not_enforced(conn)
            test_shared_modules(conn)

        bu.stop_server(proc)
        proc = None
        write_config(work_dir, scripts_enabled=True, triggers_enabled=True, max_attempts=2, retry_backoff_ms=200)
        proc = bu.start_server(work_dir, log_path)

        interrupted = admin_conn()
        arrange_a_commit_interrupted_past_its_commit_point(interrupted, work_dir)
        print("\n  Killing the server without a drain ...")
        proc.kill()
        proc.wait(timeout=30)
        proc = None
        interrupted.close()
        bu.restore_access(fenced_collection_folder(work_dir), 0o755)
        check("the durable commit marker outlived the kill", bu.local_commit_markers(work_dir) == 1,
              "with no marker there is nothing for the restart to finish, so what follows would be vacuous")
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            shared.test_shared_modules_survive_a_restart(conn, work_dir, PROJECT)
            test_a_recovered_commit_fires_its_triggers(conn)
            test_a_custom_shaped_history_row_survives_the_restart(conn)
            test_an_unreadable_trigger_file_is_not_an_empty_one(conn, work_dir)
            test_a_corrupt_trigger_file_is_not_an_empty_one(conn, work_dir)
            test_an_unparseable_definition_is_answered_not_dropped(conn, work_dir)
            test_a_deleted_definition_stops_being_served(conn)
            test_retry_and_dead_lettering(conn)
            test_trigger_runs_that_cannot_be_read_are_an_error(conn, work_dir)
            test_dropping_a_collection_discards_its_dead_lettered_runs(conn)
            test_a_replayed_dead_letter_gets_a_full_budget(conn)
            test_same_named_triggers_in_one_transaction_dead_letter_their_own_run(conn)
            test_a_host_call_with_too_few_arguments_dead_letters(conn)
            test_a_retried_trigger_sees_its_original_fired_at(conn)
            test_a_dead_letter_with_a_custom_shaped_error_stays_readable(conn)
            test_a_post_commit_error_applies_its_effects_once(conn)
            test_recorded_run_count_includes_the_dead_lettered(conn)
            arrange_a_triggered_commit_cut_by_a_kill(conn)
        print("\n  Killing the server in the middle of the trigger drain ...")
        proc.kill()
        proc.wait(timeout=30)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_a_triggered_commit_fires_exactly_once_across_a_restart(conn)

        bu.stop_server(proc)
        proc = None
        write_config(work_dir, scripts_enabled=True, triggers_enabled=True, max_attempts=3,
                     retry_backoff_ms=LONG_RETRY_BACKOFF_MS, retry_max_backoff_ms=LONG_RETRY_BACKOFF_MS)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            arrange_a_pending_trigger_retry(conn)
        test_shutdown_does_not_wait_out_its_budget(proc)
        proc = None

        write_config(work_dir, scripts_enabled=True, triggers_enabled=True, max_attempts=3,
                     retry_backoff_ms=200, clustered=True)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_a_run_left_pending_standalone_is_replayed_once_clustered(conn)
        bu.stop_server(proc)
        proc = None

        write_config(work_dir, scripts_enabled=True, triggers_enabled=True,
                     scriptRunHistoryMaxRows=HISTORY_CAP, scriptRunHistorySweepIntervalMs=1000)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_the_history_size_cap_keeps_the_newest_rows(conn)
        bu.stop_server(proc)
        proc = None

        write_config(work_dir, scripts_enabled=True, triggers_enabled=True, history_retention_ms=1000,
                     scriptRunHistorySweepIntervalMs=1000)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_retention_empties_history(conn)
        bu.stop_server(proc)
        proc = None

        write_config(work_dir, scripts_enabled=True, triggers_enabled=True)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            many_dead_history = arrange_many_dead_lettered_runs(conn)
        bu.stop_server(proc)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_sweep_with_many_dead_lettered_runs_is_cheap(conn, log_path, many_dead_history)
        bu.stop_server(proc)
        proc = None

        write_config(work_dir, scripts_enabled=True, triggers_enabled=True,
                     maxDeadLetteredRunsPerProject=DEAD_LETTER_CAP)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_dead_letter_cap_drops_oldest(conn, log_path)
        bu.stop_server(proc)
        proc = None

        echo = resources.EchoServer()
        write_config(work_dir, scripts_enabled=True, triggers_enabled=True, history_include_logs=True,
                     history_kinds=f"{resources.SERVICE_HISTORY_KINDS},BEFORE_TRIGGER", maxResourcesPerProject=resources.CAP,
                     httpPort=HTTP_PORT, **resources.service_config(echo))
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_resources(conn, echo, log_path)
            test_a_before_triggers_row_names_the_writer(conn)
        bu.stop_server(proc)
        proc = None
        echo.close()

        write_config(work_dir, scripts_enabled=True, triggers_enabled=None, max_attempts=2, retry_backoff_ms=100,
                     trigger_timeout_ms=SHORT_TRIGGER_TIMEOUT_MS, triggerMaxTimeoutMs=TRIGGER_CEILING_MS)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_triggers_fire_with_the_shipped_defaults(conn)
            test_a_trigger_timeout_outlives_trigger_timeout_ms(conn)
            test_trigger_timeout_refusals(conn)
        bu.stop_server(proc)
        proc = None

        write_config(work_dir, scripts_enabled=False, triggers_enabled=False)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            test_switches_off(conn)
    except Exception as exc:  # noqa: BLE001 - the suite reports rather than propagates
        print(f"\nunexpected failure: {exc}", file=sys.stderr)
        bu.dump_log(log_path)
        bu.record_failure()
    finally:
        bu.stop_server(proc)

    bu.summary(on_failure=lambda: bu.dump_log(log_path))


if __name__ == "__main__":
    main()
