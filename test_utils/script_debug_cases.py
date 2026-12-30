import collections
import os
import threading
import time
import urllib.request
from typing import Optional

import base_utils as bu
from base_utils import check, check_code, check_field, check_status, section

PROJECT = "script_control_project"
DEBUG_COLL = "debugged"
HTTP_PORT = int(os.environ.get("SCRIPT_CONTROL_HTTP_PORT", "8987"))
MAX_PAUSE_MS = 3000
MAX_SESSIONS = 3
DEV_USER = "dbg_dev"
DEV_PASSWORD = "dbg_dev_password1"

LIBRARY = "export function double(x) {\n    const y = x * 2;\n    return y;\n}\n"
TARGET = ('import { double } from "procedures/dbglib";\nimport args from "args";\nconst start = args.n;\n'
          "const value = double(start);\nreturn value + 1;\n")
ENTRY = 'import args from "args";\nconst id = args.pathParams.id;\nreturn { status: 200, body: { id } };\n'
BEFORE_TRIGGER = ("export default function (document, context) {\n    const total = document.qty * 2;\n"
        "    return { ...document, total };\n}\n")
AFTER = 'import args from "args";\nconst seen = args.id;\nconsole.log("after " + seen);\n'
STATEMENT = "const a = 2;\ndebugger;\nreturn a;\n"
THROWER = "const value = 1;\nthrow new TypeError('bad value ' + value);\n"
SCRIPTED = ('import { double } from "procedures/dbglib";\nimport args from "args";\nconst first = args.n;\n'
            "const doubled = double(first);\nreturn doubled + 1;\n")
SPIN = "let n = 0;\nwhile (n >= 0) {\n    n++;\n}\nreturn n;\n"
TRANSACTIONAL = ('import db from "db";\nimport args from "args";\nconst before = args.n;\nreturn db.transaction(() => {\n'
                 f'    db.save(db.name, "{DEBUG_COLL}", {{ _id: "dbg-tx", n: before }});\n    return before;\n}});\n')


def config_settings(debug_enabled: bool = True) -> dict:
    return {"httpPort": HTTP_PORT, "scriptDebugEnabled": debug_enabled, "scriptDebugMaxPauseMs": MAX_PAUSE_MS,
            "maxDebugSessions": MAX_SESSIONS}


def is_push(frame: dict) -> bool:
    return frame.get("type") == "DEBUG_ATTACH" and (frame.get("isEvent") is True or frame.get("errorCode") == "410-2")


class DebugConn(bu.Conn):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.pushed: collections.deque = collections.deque()

    def _read_response(self, strict: bool = False) -> dict:
        while True:
            frame = super()._read_response(strict)
            if not is_push(frame):
                return frame
            self.pushed.append(frame)

    def event(self, name: str, timeout_s: float = 15.0) -> Optional[dict]:
        deadline = time.monotonic() + timeout_s
        while time.monotonic() < deadline:
            while self.pushed:
                frame = self.pushed.popleft()
                if frame.get("event") == name or (name == "ended-session" and frame.get("errorCode") == "410-2"):
                    return frame
            frame = self.recv(timeout=0.2)
            if frame is not None:
                self.pushed.append(frame)
        return None

    def attach(self, **extra) -> dict:
        return self.send({"type": "DEBUG_ATTACH", "project": PROJECT, **extra})

    def breakpoints(self, session: str, procedure: str, breakpoints: list) -> dict:
        return self.send({"type": "DEBUG_SET_BREAKPOINTS", "sessionId": session, "procedureName": procedure,
                          "breakpoints": breakpoints})

    def run_op(self, op: str, session: str, run: str, **extra) -> dict:
        return self.send({"type": op, "sessionId": session, "runId": run, **extra})

    def control(self, session: str, run: Optional[str], action: str) -> dict:
        payload = {"type": "DEBUG_CONTROL", "sessionId": session, "action": action}
        if run is not None:
            payload["runId"] = run
        return self.send(payload)

    def detach(self, session: str) -> dict:
        return self.send({"type": "DEBUG_DETACH", "sessionId": session})


def debug_conn(username: Optional[str] = None, password: Optional[str] = None) -> DebugConn:
    conn = DebugConn(timeout=60)
    response = conn.authenticate(username, password)
    if response.get("status") != "OK":
        conn.close()
        raise RuntimeError(f"debug auth failed: {response}")
    return conn


class Background:
    def __init__(self, work):
        self.result = None
        self._thread = threading.Thread(target=self._run, args=(work,), daemon=True)
        self._thread.start()

    def _run(self, work):
        self.result = work()

    def join(self, timeout_s: float = 30.0):
        self._thread.join(timeout_s)
        return self.result


def send_once(payload: dict) -> dict:
    conn = debug_conn()
    try:
        return conn.send(payload)
    finally:
        conn.close()


def call_in_background(name: str, n: int, username=None, password=None) -> Background:
    def work():
        conn = debug_conn(username, password)
        try:
            return conn.send({"type": "CALL_PROCEDURE", "project": PROJECT, "name": name,
                              "args": {"n": n}})
        finally:
            conn.close()
    return Background(work)


def attached(conn: DebugConn, **extra) -> str:
    response = conn.attach(**extra)
    check_status("DEBUG_ATTACH succeeds", response, "OK")
    return response.get("sessionId", "")


def setup(admin) -> None:
    section("Debugging — setup")
    for name, source in (("dbglib", LIBRARY), ("dbgmain", TARGET), ("dbgentry", ENTRY), ("dbgtrigger", BEFORE_TRIGGER),
                         ("dbgafter", AFTER), ("dbgstatement", STATEMENT), ("dbgthrow", THROWER),
                         ("dbgspin", SPIN), ("dbgtx", TRANSACTIONAL)):
        check_status(f"SAVE_PROCEDURE {name}", admin.send({"type": "SAVE_PROCEDURE", "project": PROJECT,
                                                           "name": name, "source": source}), "OK")
    check_status("CREATE_COLLECTION for the before triggers",
                 admin.send({"type": "CREATE_COLLECTION", "project": PROJECT, "collection": DEBUG_COLL}),
                 "OK")
    check_status("SAVE_ENTRYPOINT GET /dbg/{id}",
                 admin.send({"type": "SAVE_ENTRYPOINT", "project": PROJECT, "name": "dbgentry",
                             "method": "GET", "path": "/dbg/{id}", "procedureName": "dbgentry",
                             "timeoutMs": 500}), "OK")
    check_status("CREATE_USER for a MANAGE developer who owns nothing",
                 admin.send({"type": "CREATE_USER", "username": DEV_USER, "password": DEV_PASSWORD, "admin": False,
                             "globalPermissions": [], "projectPermissions": {PROJECT: "READ_WRITE"},
                             "collectionPermissions": {}, "scriptPermissions": {PROJECT: "MANAGE"}}), "OK")


def test_breakpoints_and_inspection() -> None:
    section("Debugging — a breakpoint pauses CALL_PROCEDURE and every inspection answers")
    with debug_conn() as debugger:
        attachment = debugger.attach()
        check_status("DEBUG_ATTACH succeeds", attachment, "OK")
        check_field("the session's nodeIds name the standalone node", attachment, "nodeIds", ["local"])
        session = attachment.get("sessionId", "")
        placed = debugger.breakpoints(session, "dbgmain", [{"line": 4}, {"line": 99}])
        check_status("DEBUG_SET_BREAKPOINTS succeeds", placed, "OK")
        check_field("so do the breakpoints'", placed, "nodeIds", ["local"])
        verified = [b.get("verified") for b in placed.get("breakpoints") or []]
        check("line 4 is verified and line 99 is not", verified == [True, False], f"got {placed!r}")
        listing = debugger.send({"type": "LIST_PROCEDURES", "project": PROJECT})
        hashes = {p.get("name"): p.get("sourceHash") for p in listing.get("procedures") or []}
        check("sourceHash matches LIST_PROCEDURES", placed.get("sourceHash") == hashes.get("dbgmain"),
              f"{placed.get('sourceHash')!r} vs {hashes.get('dbgmain')!r}")

        call = call_in_background("dbgmain", 5)
        stopped = debugger.event("stopped") or {}
        run = stopped.get("runId", "")
        check("the run stops at line 4 of dbgmain",
              stopped.get("module") == "procedures/dbgmain" and stopped.get("line") == 4
              and stopped.get("kind") == "CALL_PROCEDURE" and stopped.get("reason") == "breakpoint",
              f"got {stopped!r}")
        check("the event names the node running it", stopped.get("nodeId") == "local", f"got {stopped!r}")
        trace = debugger.run_op("DEBUG_STACK_TRACE", session, run, startFrame=0, levels=0)
        check("the stack has the procedure's frame", (trace.get("frames") or [{}])[0].get("line") == 4,
              f"got {trace!r}")
        scopes = debugger.run_op("DEBUG_SCOPES", session, run, frameId=0)
        reference = ((scopes.get("scopes") or [{}])[0]).get("variablesReference", 0)
        variables = debugger.run_op("DEBUG_VARIABLES", session, run, variablesReference=reference)
        names = {v.get("name"): v.get("value") for v in variables.get("variables") or []}
        check("the variables show start = 5", names.get("start") == "5", f"got {names!r}")
        evaluated = debugger.run_op("DEBUG_EVALUATE", session, run, frameId=0, expression="start * 10")
        check("DEBUG_EVALUATE answers 50", evaluated.get("value") == "50", f"got {evaluated!r}")
        check_code("a throwing expression answers 400-55",
                   debugger.run_op("DEBUG_EVALUATE", session, run, frameId=0, expression="null.boom"), "ERROR",
                   "400-55")
        check_status("STEP_INTO", debugger.control(session, run, "STEP_INTO"), "OK")
        stepped = debugger.event("stopped") or {}
        check("the step lands in procedures/dbglib", stepped.get("module") == "procedures/dbglib"
              and stepped.get("reason") == "step", f"got {stepped!r}")
        source = debugger.run_op("DEBUG_SOURCE", session, run, module="procedures/dbglib")
        check("DEBUG_SOURCE answers the library", source.get("source") == LIBRARY, f"got {source!r}")
        check_status("STEP_OUT", debugger.control(session, run, "STEP_OUT"), "OK")
        stepped_out = debugger.event("stopped") or {}
        check("stepping out returns to dbgmain", stepped_out.get("module") == "procedures/dbgmain",
              f"got {stepped_out!r}")
        check_status("CONTINUE", debugger.control(session, run, "CONTINUE"), "OK")
        answer = call.join() or {}
        check("the call answers 11", answer.get("result") == 11, f"got {answer!r}")
        ended = debugger.event("ended") or {}
        check("the run reports ended ok", ended.get("outcome") == "OK", f"got {ended!r}")
        check_code("asking about a finished run answers 409-25",
                   debugger.run_op("DEBUG_STACK_TRACE", session, run, startFrame=0, levels=0), "ERROR", "409-25")
        check_status("DEBUG_DETACH", debugger.detach(session), "OK")


def run_script_in_background(script: str, n: int) -> Background:
    return Background(lambda: send_once({"type": "RUN_SCRIPT", "project": PROJECT, "script": script,
                                         "args": {"n": n}}))


def test_script_breakpoints() -> None:
    section("Debugging — breakpoints keyed by an ad-hoc script's source pause its RUN_SCRIPT")
    with debug_conn() as debugger:
        session = attached(debugger, kinds=["RUN_SCRIPT"])
        placed = debugger.send({"type": "DEBUG_SET_BREAKPOINTS", "sessionId": session, "script": SCRIPTED,
                                "breakpoints": [{"line": 4}, {"line": 99}]})
        check_status("DEBUG_SET_BREAKPOINTS with a script succeeds", placed, "OK")
        source_hash = placed.get("sourceHash")
        check("the answer carries the script's hash and no procedure",
              isinstance(source_hash, str) and len(source_hash) == 64 and "procedureName" not in placed,
              f"got {placed!r}")
        verified = [b.get("verified") for b in placed.get("breakpoints") or []]
        check("line 4 is verified and line 99 is not", verified == [True, False], f"got {placed!r}")

        other = run_script_in_background(SCRIPTED + "\n", 1).join() or {}
        check("a script with other text runs through", other.get("result") == 3, f"got {other!r}")
        run = run_script_in_background(SCRIPTED, 5)
        stopped = debugger.event("stopped") or {}
        run_id = stopped.get("runId", "")
        check("the run stops at line 4 of main",
              stopped.get("module") == "main" and stopped.get("line") == 4 and stopped.get("kind") == "RUN_SCRIPT"
              and stopped.get("reason") == "breakpoint", f"got {stopped!r}")
        trace = debugger.run_op("DEBUG_STACK_TRACE", session, run_id, startFrame=0, levels=0)
        top = (trace.get("frames") or [{}])[0]
        check("the frame is main with the script's hash", top.get("module") == "main"
              and top.get("sourceHash") == source_hash, f"got {trace!r}")
        source = debugger.run_op("DEBUG_SOURCE", session, run_id, module="main")
        check("DEBUG_SOURCE of main answers the script", source.get("source") == SCRIPTED, f"got {source!r}")
        check_status("STEP_INTO", debugger.control(session, run_id, "STEP_INTO"), "OK")
        stepped = debugger.event("stopped") or {}
        check("the step lands in the imported procedure", stepped.get("module") == "procedures/dbglib",
              f"got {stepped!r}")
        check_status("CONTINUE", debugger.control(session, run_id, "CONTINUE"), "OK")
        answer = run.join() or {}
        check("the script answers 11", answer.get("result") == 11, f"got {answer!r}")

        cleared = debugger.send({"type": "DEBUG_SET_BREAKPOINTS", "sessionId": session, "script": SCRIPTED,
                                 "breakpoints": []})
        check_field("an empty list answers the same hash", cleared, "sourceHash", source_hash)
        again = run_script_in_background(SCRIPTED, 2).join() or {}
        check("once cleared the script runs through", again.get("result") == 5, f"got {again!r}")
        check_code("procedureName and script together answer 400-1",
                   debugger.send({"type": "DEBUG_SET_BREAKPOINTS", "sessionId": session, "procedureName": "dbgmain",
                                  "script": SCRIPTED, "breakpoints": []}), "ERROR", "400-1")
        unparsed = debugger.send({"type": "DEBUG_SET_BREAKPOINTS", "sessionId": session, "script": "const = ;",
                                  "breakpoints": [{"line": 1}]})
        message = ((unparsed.get("breakpoints") or [{}])[0]).get("message") or ""
        check("a script that does not parse leaves its breakpoints unverified",
              message.startswith("The script does not parse"), f"got {unparsed!r}")
        debugger.detach(session)


def test_entrypoint_pause_outlives_its_timeout() -> None:
    section("Debugging — an entrypoint paused longer than its timeout still answers 200")
    with debug_conn() as debugger:
        session = attached(debugger)
        debugger.breakpoints(session, "dbgentry", [{"line": 2}])
        request = Background(lambda: urllib.request.urlopen(
            f"http://127.0.0.1:{HTTP_PORT}/{PROJECT}/dbg/o7", timeout=30).status)
        stopped = debugger.event("stopped") or {}
        check("the entrypoint run stops", stopped.get("kind") == "ENTRYPOINT", f"got {stopped!r}")
        time.sleep(2.0)
        debugger.control(session, stopped.get("runId"), "CONTINUE")
        check("the HTTP request still answers 200", request.join() == 200, f"got {request.result!r}")


def test_triggers_and_schedules() -> None:
    section("Debugging — before triggers, after triggers and schedules pause too")
    with debug_conn() as admin, debug_conn() as debugger:
        session = attached(debugger)
        debugger.breakpoints(session, "dbgtrigger", [{"line": 2}])
        debugger.breakpoints(session, "dbgafter", [{"line": 2}])
        check_status("SAVE_TRIGGER before", admin.send({"type": "SAVE_TRIGGER", "project": PROJECT,
                                                       "collection": DEBUG_COLL, "name": "dbgbefore",
                                                       "events": ["CREATED"], "procedureName": "dbgtrigger",
                                                       "timing": "BEFORE"}), "OK")
        save = Background(lambda: send_once({"type": "SAVE", "project": PROJECT, "collection": DEBUG_COLL,
                                             "document": {"_id": "h1", "qty": 2}}))
        stop = debugger.event("stopped") or {}
        check("the before trigger stops holding locks", stop.get("kind") == "BEFORE_TRIGGER"
              and stop.get("holdsLocks") is True, f"got {stop!r}")
        check("the SAVE waits while the before trigger is paused", save.join(0.5) is None)
        debugger.control(session, stop.get("runId"), "CONTINUE")
        check_status("the SAVE succeeds once the before trigger continues", save.join() or {}, "OK")
        admin.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": DEBUG_COLL,
                    "name": "dbgbefore"})

        check_status("SAVE_TRIGGER after", admin.send({"type": "SAVE_TRIGGER", "project": PROJECT,
                                                      "collection": DEBUG_COLL, "name": "dbgafter",
                                                      "events": ["CREATED"], "procedureName": "dbgafter"}), "OK")
        check_status("SAVE fires the after trigger", admin.send({"type": "SAVE", "project": PROJECT,
                                                                "collection": DEBUG_COLL,
                                                                "document": {"_id": "h2", "qty": 1}}), "OK")
        trigger = debugger.event("stopped") or {}
        check("the after trigger stops without holding locks", trigger.get("kind") == "TRIGGER"
              and trigger.get("holdsLocks") is False, f"got {trigger!r}")
        debugger.control(session, trigger.get("runId"), "CONTINUE")
        admin.send({"type": "DELETE_TRIGGER", "project": PROJECT, "collection": DEBUG_COLL,
                    "name": "dbgafter"})

        check_status("SAVE_SCHEDULE on dbgafter", admin.send({"type": "SAVE_SCHEDULE", "project": PROJECT,
                                                             "name": "dbgjob", "procedureName": "dbgafter",
                                                             "intervalMs": 300, "args": {"id": "s"}}), "OK")
        scheduled = debugger.event("stopped") or {}
        check("the scheduled run stops", scheduled.get("kind") == "SCHEDULE", f"got {scheduled!r}")
        admin.send({"type": "DELETE_SCHEDULE", "project": PROJECT, "name": "dbgjob"})
        debugger.control(session, scheduled.get("runId"), "CONTINUE")
        debugger.detach(session)


def test_transaction_locks() -> None:
    section("Debugging — a run reports holding locks only while its transaction has written")
    with debug_conn() as debugger:
        session = attached(debugger)
        debugger.breakpoints(session, "dbgtx", [{"line": 3}, {"line": 6}])
        call = call_in_background("dbgtx", 4)
        before = debugger.event("stopped") or {}
        check("paused before the transaction, no locks", before.get("line") == 3
              and before.get("holdsLocks") is False, f"got {before!r}")
        debugger.control(session, before.get("runId"), "CONTINUE")
        inside = debugger.event("stopped") or {}
        check("paused after the transaction wrote, locks held", inside.get("line") == 6
              and inside.get("holdsLocks") is True, f"got {inside!r}")
        write = Background(lambda: send_once({"type": "SAVE", "project": PROJECT, "collection": DEBUG_COLL,
                                              "document": {"_id": "dbg-tx-other", "qty": 1}}))
        check("a write to that collection waits while the run is paused", write.join(0.5) is None)
        debugger.control(session, inside.get("runId"), "CONTINUE")
        check_status("the waiting write succeeds once the run continues", write.join() or {}, "OK")
        check_field("the transactional call returns", call.join() or {}, "result", 4)
        debugger.detach(session)


def test_statements_conditions_logpoints_and_throws() -> None:
    section("Debugging — debugger statements, conditions, logpoints and thrown errors")
    with debug_conn() as debugger:
        session = attached(debugger, pauseOnThrow=True)
        call = call_in_background("dbgstatement", 0)
        stopped = debugger.event("stopped") or {}
        check("a debugger statement pauses with no breakpoint", stopped.get("reason") == "debugger",
              f"got {stopped!r}")
        debugger.control(session, stopped.get("runId"), "CONTINUE")
        check("the call completes", (call.join() or {}).get("result") == 2)

        debugger.breakpoints(session, "dbgmain", [{"line": 4, "condition": "start > 100"},
                                                  {"line": 3, "logMessage": "start is {args.n}"}])
        answer = call_in_background("dbgmain", 4).join() or {}
        check("a false condition and a logpoint never pause", answer.get("result") == 9, f"got {answer!r}")
        output = debugger.event("output") or {}
        check("the logpoint reports its text", output.get("category") == "logpoint"
              and output.get("text") == "start is 4", f"got {output!r}")

        thrown = call_in_background("dbgthrow", 0)
        exception = debugger.event("stopped") or {}
        check("pauseOnThrow stops at the throw", exception.get("reason") == "exception"
              and exception.get("errorName") == "TypeError"
              and exception.get("errorMessage") == "bad value 1", f"got {exception!r}")
        debugger.control(session, exception.get("runId"), "CONTINUE")
        check_code("the call still fails with the error", thrown.join() or {}, "ERROR", "400-9")
        debugger.detach(session)


def test_release_paths(admin) -> None:
    section("Debugging — cancel, the pause limit and a closed debugger release a paused run")
    with debug_conn() as debugger:
        session = attached(debugger)
        debugger.breakpoints(session, "dbgmain", [{"line": 4}])
        call = call_in_background("dbgmain", 1)
        stopped = debugger.event("stopped") or {}
        check("CANCEL_SCRIPT_RUN cancels the paused run",
              admin.send({"type": "CANCEL_SCRIPT_RUN", "runId": stopped.get("runId")}).get("cancelled") is True)
        check_code("the caller answers 408-2", call.join() or {}, "ERROR", "408-2")

        call = call_in_background("dbgmain", 1)
        debugger.event("stopped")
        released = debugger.event("released", timeout_s=MAX_PAUSE_MS / 1000 + 10) or {}
        check("a pause past scriptDebugMaxPauseMs is released", released.get("reason") == "pauseLimit",
              f"got {released!r}")
        check("the released call completes", (call.join() or {}).get("result") == 3)

    debugger = debug_conn()
    session = attached(debugger)
    debugger.breakpoints(session, "dbgmain", [{"line": 4}])
    call = call_in_background("dbgmain", 2)
    debugger.event("stopped")
    debugger.close()
    check("closing the debugger's connection lets the call complete", (call.join() or {}).get("result") == 5)


def test_late_attach_and_session_pause(admin) -> None:
    section("Debugging — a session attached mid-run pauses it on request")
    call = call_in_background("dbgspin", 0)
    bu.wait_until(lambda: bool(admin.send({"type": "LIST_SCRIPT_RUNS"}).get("runs")), 15.0, 0.1)
    with debug_conn() as debugger:
        session = attached(debugger)
        check_status("a session-wide PAUSE", debugger.control(session, None, "PAUSE"), "OK")
        stopped = debugger.event("stopped") or {}
        check("the running loop pauses", stopped.get("reason") == "pause", f"got {stopped!r}")
        admin.send({"type": "CANCEL_SCRIPT_RUN", "runId": stopped.get("runId")})
        check_code("the cancelled loop answers 408-2", call.join() or {}, "ERROR", "408-2")


def test_authority() -> None:
    section("Debugging — a MANAGE user pauses only the runs that run as them")
    with debug_conn(DEV_USER, DEV_PASSWORD) as debugger:
        session = attached(debugger)
        debugger.breakpoints(session, "dbgmain", [{"line": 4}])
        admin_answer = call_in_background("dbgmain", 2).join() or {}
        check("the admin's call is not paused", admin_answer.get("result") == 5, f"got {admin_answer!r}")
        check("no event reached the developer", debugger.event("stopped", timeout_s=0.5) is None)
        own = call_in_background("dbgmain", 2, DEV_USER, DEV_PASSWORD)
        stopped = debugger.event("stopped") or {}
        check("the developer's own call pauses", stopped.get("kind") == "CALL_PROCEDURE", f"got {stopped!r}")
        debugger.control(session, stopped.get("runId"), "CONTINUE")
        check("the developer's call completes", (own.join() or {}).get("result") == 5)


def test_errors() -> None:
    section("Debugging — refusals")
    with debug_conn() as first, debug_conn() as other:
        session = attached(first)
        check_code("a session from another connection answers 404-15", other.detach(session), "NOT_FOUND",
                   "404-15")
        check_code("an unknown project answers 404-4", other.send({"type": "DEBUG_ATTACH",
                                                                  "project": "no_such_project"}),
                   "NOT_FOUND", "404-4")
        check_code("a malformed runId answers 400-1",
                   first.run_op("DEBUG_SCOPES", session, "not-a-uuid", frameId=0), "ERROR", "400-1")
        check_code("attaching to kind SERVICE, which never pauses, answers 400-1",
                   other.attach(kinds=["SERVICE"]), "ERROR", "400-1")
        check_code("and so does naming it beside another kind",
                   other.attach(kinds=["CALL_PROCEDURE", "SERVICE"]), "ERROR", "400-1")
        check_code("DEBUG_CONFIGURE refuses it too",
                   first.send({"type": "DEBUG_CONFIGURE", "sessionId": session, "kinds": ["SERVICE"]}),
                   "ERROR", "400-1")
        extra = [debug_conn() for _ in range(MAX_SESSIONS)]
        try:
            answers = [conn.attach() for conn in extra]
            check_code("one session past maxDebugSessions answers 503-23", answers[-1], "ERROR", "503-23")
        finally:
            for conn in extra:
                conn.close()
    runner = debug_conn()
    try:
        check_status("CREATE_USER for a RUN-only user",
                     runner.send({"type": "CREATE_USER", "username": "dbg_runner", "password": "dbg_runner_pw1",
                                  "admin": False, "globalPermissions": [],
                                  "projectPermissions": {PROJECT: "READ_WRITE"}, "collectionPermissions": {},
                                  "scriptPermissions": {PROJECT: "RUN"}}), "OK")
    finally:
        runner.close()
    with debug_conn("dbg_runner", "dbg_runner_pw1") as weak:
        check_code("attaching without MANAGE answers 403-1", weak.attach(), "FORBIDDEN", "403-1")


def test_disabled() -> None:
    section("Debugging — scriptDebugEnabled=false refuses every DEBUG_* operation")
    with debug_conn() as conn:
        check_code("DEBUG_ATTACH answers 403-7", conn.attach(), "FORBIDDEN", "403-7")


def run_all(admin) -> None:
    setup(admin)
    test_breakpoints_and_inspection()
    test_script_breakpoints()
    test_entrypoint_pause_outlives_its_timeout()
    test_triggers_and_schedules()
    test_transaction_locks()
    test_statements_conditions_logpoints_and_throws()
    test_release_paths(admin)
    test_late_attach_and_session_pause(admin)
    test_authority()
    test_errors()


def cleanup(admin) -> None:
    for user in (DEV_USER, "dbg_runner"):
        admin.send({"type": "DELETE_USER", "username": user})
