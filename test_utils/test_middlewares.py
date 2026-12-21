import base64
import os
import subprocess
import sys
import tempfile

import base_utils as bu
import http_utils as hu
from base_utils import check, check_code, check_status, section

HOST = "127.0.0.1"
PORT = int(os.environ.get("MIDDLEWARE_TEST_PORT", "9461"))
HTTP_PORT = int(os.environ.get("MIDDLEWARE_HTTP_PORT", "9462"))
ADMIN_USERNAME = "admin"
PROJECT = "mw_test_project"
COLL = "orders"
SESSIONS = "sessions"
ACCESS_LOG = "access_log"
COUNTERS = "counters"
USER_PASSWORD = "password123"
LIMITED = "mw_limited"
READER = "mw_reader"
RUNNER = "mw_runner"
BASE = f"/{PROJECT}"
CLIENT_TIMEOUT_S = 120
IMPORTS = 'import args from "args";\nimport db from "db";\nimport { next, reject } from "middleware";\n'
ECHO = 'import args from "args";\nreturn args;'
AUTH = (IMPORTS + 'const token = (args.headers.authorization ?? "").replace(/^Bearer /, "");\n'
        f'const session = token === "" ? null : db.findById(db.name, "{SESSIONS}", token);\n'
        'if (session === null) {\n'
        '  reject(401, {error: "unauthorized"}, {"www-authenticate": "Bearer"});\n'
        '} else {\n'
        '  next({locals: {user: session.user}});\n'
        '}')

bu.configure(host=HOST, port=PORT, username=ADMIN_USERNAME, password=bu.PASSWORD)
HTTP = hu.HttpTarget(HOST, HTTP_PORT)
request = HTTP.request


class Conn(bu.Conn):
    def expose(self, name, method, path, script) -> dict:
        return self.send({"type": "SAVE_ENTRYPOINT", "projectName": PROJECT, "name": name, "method": method,
                          "path": path, "procedure": {"name": name, "script": script}})

    def save_middleware(self, name, phase, script=None, order=0, match=None, **extra) -> dict:
        payload = {"type": "SAVE_MIDDLEWARE", "projectName": PROJECT, "name": name, "phase": phase, "order": order}
        if script is not None:
            payload["procedure"] = {"name": f"{name}Mw", "script": script}
        if match is not None:
            payload["match"] = match
        payload.update(extra)
        return self.send(payload)

    def delete_middleware(self, name) -> dict:
        return self.send({"type": "DELETE_MIDDLEWARE", "projectName": PROJECT, "name": name})

    def list_middlewares(self) -> dict:
        return self.send({"type": "LIST_MIDDLEWARES", "projectName": PROJECT})

    def middleware(self, name) -> dict:
        listed = self.list_middlewares().get("middlewares") or []
        return next((entry for entry in listed if entry.get("name") == name), {})

    def save_doc(self, collection, document) -> dict:
        return self.send({"type": "SAVE", "projectName": PROJECT, "collectionName": collection, "object": document})

    def find(self, collection, doc_id) -> dict:
        return self.send({"type": "FIND_BY_ID", "projectName": PROJECT, "collectionName": collection,
                          "_id": doc_id}).get("object") or {}

    def write_file(self, path, data: bytes) -> dict:
        return self.send({"type": "WRITE_FILE", "projectName": PROJECT, "path": path,
                          "content": base64.b64encode(data).decode()})

    def save_mount(self, name, prefix, folder) -> dict:
        return self.send({"type": "SAVE_STATIC_MOUNT", "projectName": PROJECT, "name": name, "pathPrefix": prefix,
                          "folder": folder})

    def run_row(self, run_id) -> dict:
        def found():
            return self.send({"type": "FIND_BY_ID", "projectName": PROJECT, "collectionName": "script_runs",
                              "_id": run_id}).get("object") or None

        return bu.wait_until(found, 20, 0.3) or {}

    def scan(self, collection) -> list:
        return self.send({"type": "AGGREGATE", "projectName": PROJECT, "collectionName": collection,
                          "aggregationSteps": [{"type": "SKIP", "skip": 0}]}).get("results") or []


def admin_conn() -> Conn:
    return Conn.authenticated()


def user_conn(username: str) -> Conn:
    return Conn.authenticated(username, USER_PASSWORD)


def under(prefix: str) -> dict:
    return {"pathPrefix": prefix}


def cleanup(conn: Conn, *names):
    for name in names:
        conn.delete_middleware(name)


def write_config(work_dir: str, **overrides):
    settings = {
        "httpPort": HTTP_PORT, "scriptsEnabled": True, "scriptInstructionBudget": 2_000_000_000,
        "scriptTimeoutMs": 20000, "maxConcurrentScriptsPerUser": 0, "maxConcurrentScriptsPerProject": 0,
        "scriptRunHistoryEnabled": True, "scriptRunHistoryKinds": "CALL_PROCEDURE",
    }
    settings.update(overrides)
    bu.write_config(work_dir, PORT, **settings)


def setup_data(conn: Conn):
    section("Setup")
    check_status("create the project", conn.send({"type": "CREATE_PROJECT", "projectName": PROJECT}), "OK")
    for collection in (COLL, SESSIONS, ACCESS_LOG, COUNTERS):
        check_status(f"create {collection}", conn.send({"type": "CREATE_COLLECTION", "projectName": PROJECT,
                                                        "collectionName": collection}), "OK")
    check_status("store a session", conn.save_doc(SESSIONS, {"_id": "tok1", "user": "alice"}), "OK")
    check_status("store an order", conn.save_doc(COLL, {"_id": "o1", "qty": 2}), "OK")


def test_ingress_rewrites_request(conn: Conn):
    section("An ingress middleware rewrites the path parameters, query, headers and body the target reads")
    check_status("expose an echo", conn.expose("rewriteEcho", "POST", "/rw/{id}", ECHO), "OK")
    check_status("save the rewriting middleware", conn.save_middleware("rewriter", "INGRESS", IMPORTS + (
        'next({pathParams: {id: args.pathParams.id.toUpperCase()}, query: {added: "yes"},'
        ' headers: {authorization: null, "x-seen": "1"}, body: {replaced: args.body.original}});'),
        match=under("/rw")), "OK")
    reply = request("POST", f"{BASE}/rw/o1?keep=k", body={"original": 7}, headers={"Authorization": "Bearer x"})
    args = reply.json() if reply.status == 200 else {}
    check("it answers 200", reply.status == 200, f"got {reply.status} {reply.body!r}")
    check("the path parameter is rewritten", args.get("pathParams") == {"id": "O1"}, f"got {args}")
    check("the query gains a key and keeps the others", args.get("query") == {"keep": "k", "added": "yes"},
          f"got {args.get('query')}")
    headers = args.get("headers", {})
    check("the authorization header is stripped", "authorization" not in headers, f"got {headers}")
    check("a header is added", headers.get("x-seen") == "1", f"got {headers}")
    check("the body is replaced", args.get("body") == {"replaced": 7}, f"got {args.get('body')}")
    cleanup(conn, "rewriter")


def test_egress_rewrites_response(conn: Conn):
    section("Egress middlewares rewrite the status, headers and body, in order")
    check_status("expose a JSON answer", conn.expose("egressTarget", "GET", "/eg", "return {a: 1};"), "OK")
    check_status("the first egress changes the status and adds a header", conn.save_middleware(
        "egressOne", "EGRESS", IMPORTS + 'next({status: 202, headers: {"x-one": "1"}});', order=1,
        match=under("/eg")), "OK")
    check_status("the second replaces the body with a string", conn.save_middleware(
        "egressTwo", "EGRESS", IMPORTS + 'next({body: "was " + args.response.status});', order=2,
        match=under("/eg")), "OK")
    reply = request("GET", f"{BASE}/eg")
    check("the client gets 202", reply.status == 202, f"got {reply.status}")
    check("with the added header", reply.headers.get("x-one") == "1", f"got {reply.headers}")
    check("and a text body built from the earlier change", reply.text() == "was 202"
          and reply.headers.get("content-type", "").startswith("text/plain"), f"got {reply.headers} {reply.body!r}")
    cleanup(conn, "egressOne", "egressTwo")


def test_ingress_rewrites_a_binary_body(conn: Conn):
    section("An ingress middleware rewrites a binary request body through next({body})")
    check_status("expose a byte echo", conn.expose("byteEcho", "POST", "/bytes/echo", (
        'import args from "args";\nreturn {status: 200, headers: {"x-was-bytes": String(args.body instanceof '
        'Uint8Array)}, body: args.body};')), "OK")
    check_status("save a middleware appending a byte", conn.save_middleware("byteAppender", "INGRESS", IMPORTS + (
        'next({body: Buffer.concat([args.body, Buffer.from([0xff])])});'), match=under("/bytes")), "OK")
    sent = bytes([0x89, 0x50, 0x4e, 0x47, 0x00, 0xfe, 0x80])
    reply = request("POST", f"{BASE}/bytes/echo", body=sent, headers={"Content-Type": "application/octet-stream"})
    check("it answers 200", reply.status == 200, f"got {reply.status} {reply.body!r}")
    check("the target received the rewritten bytes as a Buffer", reply.headers.get("x-was-bytes") == "true",
          f"got {reply.headers}")
    check("and the reply is the body plus the appended byte", reply.body == sent + b"\xff", f"got {reply.body!r}")
    check("sent as octet-stream", reply.headers.get("content-type") == "application/octet-stream",
          f"got {reply.headers}")
    cleanup(conn, "byteAppender")


def test_egress_replaces_the_reply_with_bytes(conn: Conn):
    section("An egress middleware replaces the reply with bytes, and sees a byte reply as a Buffer")
    check_status("expose a JSON answer", conn.expose("jsonReply", "GET", "/egbytes/json", "return {a: 1};"), "OK")
    check_status("expose a byte answer", conn.expose("byteReply", "GET", "/egbytes/raw",
                                                     "return Buffer.from([1, 2, 3]);"), "OK")
    check_status("replace JSON replies with bytes", conn.save_middleware("byteReplacer", "EGRESS", IMPORTS + (
        'next(args.response.body instanceof Uint8Array\n'
        '  ? {body: Buffer.concat([args.response.body, Buffer.from([4])]), headers: {"content-type": "image/png"}}\n'
        '  : {body: Buffer.from([0, 255, 128])});'), match=under("/egbytes")), "OK")
    reply = request("GET", f"{BASE}/egbytes/json")
    check("the JSON reply becomes raw bytes", reply.status == 200 and reply.body == b"\x00\xff\x80",
          f"got {reply.status} {reply.body!r}")
    check("as octet-stream", reply.headers.get("content-type") == "application/octet-stream", f"got {reply.headers}")
    reply = request("GET", f"{BASE}/egbytes/raw")
    check("a byte reply reaches egress as a Buffer it can extend", reply.status == 200
          and reply.body == b"\x01\x02\x03\x04", f"got {reply.status} {reply.body!r}")
    check("with the type the middleware set", reply.headers.get("content-type") == "image/png",
          f"got {reply.headers}")
    cleanup(conn, "byteReplacer")


def test_bad_change_is_500(conn: Conn, log_path: str):
    section("A typo in next() fails the run loudly")
    check_status("expose a target", conn.expose("typoTarget", "GET", "/typo", "return 1;"), "OK")
    check_status("save a middleware with a typo", conn.save_middleware(
        "typo", "INGRESS", IMPORTS + 'next({header: {a: "1"}});', match=under("/typo")), "OK")
    reply = request("GET", f"{BASE}/typo")
    check("it answers 500", reply.status == 500, f"got {reply.status}")
    run_id = reply.json().get("runId", "?") if reply.status == 500 else "?"
    check("the log names the offending key", any(
        run_id in line and "'header'" in line for line in bu.read_log(log_path).splitlines()), "no log line")
    cleanup(conn, "typo")


def test_auth_filter_rejects_and_passes(conn: Conn):
    section("An auth filter rejects without a token and hands the user to the target with one")
    check_status("expose a whoami", conn.expose("whoami", "GET", "/auth/me",
                                                'import args from "args";\nreturn {user: args.locals.user};'), "OK")
    check_status("save the auth filter", conn.save_middleware("authFilter", "INGRESS", AUTH, order=10,
                                                              match=under("/auth")), "OK")
    reply = request("GET", f"{BASE}/auth/me")
    check("no token is 401", reply.status == 401, f"got {reply.status}")
    check("with WWW-Authenticate", reply.headers.get("www-authenticate") == "Bearer", f"got {reply.headers}")
    reply = request("GET", f"{BASE}/auth/me", headers={"Authorization": "Bearer nope"})
    check("an unknown token is 401", reply.status == 401, f"got {reply.status}")
    reply = request("GET", f"{BASE}/auth/me", headers={"Authorization": "Bearer tok1"})
    check("a valid token reaches the target with the user", reply.status == 200
          and reply.json() == {"user": "alice"}, f"got {reply.status} {reply.body!r}")


def test_a_live_entrypoint_behind_the_auth_filter(conn: Conn):
    section("A live entrypoint behind the auth filter streams only with a token, and egress tags its head")
    script = ('import args from "args";\nimport { stream } from "live";\n'
              f'stream({{collection: "{COLL}", steps: []}}, {{headers: {{"x-user": args.locals.user}}}});')
    check_status("expose a live entrypoint", conn.send({
        "type": "SAVE_ENTRYPOINT", "projectName": PROJECT, "name": "authLive", "method": "GET",
        "path": "/auth/live", "live": True, "procedure": {"name": "authLive", "script": script}}), "OK")
    check_status("save an egress tagger", conn.save_middleware(
        "liveTag", "EGRESS", IMPORTS + 'next({headers: {"x-body-null": String(args.response.body === null)}});',
        match=under("/auth/live")), "OK")
    with hu.SseStream(HOST, HTTP_PORT, f"{BASE}/auth/live") as refused:
        check("no token is 401 and no stream", refused.status == 401, f"got {refused.status}")
    with hu.SseStream(HOST, HTTP_PORT, f"{BASE}/auth/live", {"Authorization": "Bearer tok1"}) as stream:
        check("a token opens the stream", stream.status == 200
              and stream.headers.get("content-type", "").startswith("text/event-stream"),
              f"got {stream.status} {stream.headers}")
        check("the procedure saw the ingress locals", stream.headers.get("x-user") == "alice", f"got {stream.headers}")
        check("egress saw no body", stream.headers.get("x-body-null") == "true", f"got {stream.headers}")
        first = stream.next_event()
        check("the first event carries the orders", first is not None and any(
            row.get("_id") == "o1" for row in first["data"]), f"got {first}")
    cleanup(conn, "liveTag")
    check_status("delete the live entrypoint", conn.send({"type": "DELETE_ENTRYPOINT", "projectName": PROJECT,
                                                          "name": "authLive"}), "OK")


def test_cache_hit_short_circuits(conn: Conn):
    section("A cache hit answers 200 from the middleware and the target never runs")
    script = (f'import db from "db";\nconst c = db.findById(db.name, "{COUNTERS}", "target") ?? {{_id: "target", n: 0}};'
              f'\nc.n = c.n + 1;\ndb.save(db.name, "{COUNTERS}", c);\nreturn "fresh";')
    check_status("expose a counting target", conn.expose("counted", "GET", "/cache/item", script), "OK")
    check_status("save a cache that always hits", conn.save_middleware(
        "cache", "INGRESS", IMPORTS + 'reject(200, "cached");', match=under("/cache")), "OK")
    reply = request("GET", f"{BASE}/cache/item")
    check("the cached body is served", reply.status == 200 and reply.text() == "cached", f"got {reply.body!r}")
    check("the target never ran", conn.find(COUNTERS, "target") == {}, f"got {conn.find(COUNTERS, 'target')}")
    cleanup(conn, "cache")
    check("without the cache the target runs", request("GET", f"{BASE}/cache/item").text() == "fresh", "")


def test_egress_sees_ingress_rejects_and_target_failures(conn: Conn):
    section("An egress access log records ingress rejections and target failures too")
    check_status("expose a failing target", conn.expose("failing", "GET", "/log/fail", "throw new Error('boom');"),
                 "OK")
    check_status("expose a guarded target", conn.expose("guarded", "GET", "/log/guarded", "return 1;"), "OK")
    check_status("guard it", conn.save_middleware("logGuard", "INGRESS", IMPORTS + "reject(401);",
                                                  match={"entrypoints": ["guarded"]}), "OK")
    check_status("log every response", conn.save_middleware("accessLog", "EGRESS", IMPORTS + (
        f'db.save(db.name, "{ACCESS_LOG}", {{path: args.path, status: args.response.status}});\nnext();'),
        match=under("/log")), "OK")
    check("the guarded route is 401", request("GET", f"{BASE}/log/guarded").status == 401, "")
    check("the failing route is 500", request("GET", f"{BASE}/log/fail").status == 500, "")
    statuses = sorted(row.get("status") for row in conn.scan(ACCESS_LOG))
    check("the access log holds both", statuses == [401, 500], f"got {statuses}")
    cleanup(conn, "logGuard", "accessLog")


def test_order_and_ties(conn: Conn):
    section("Middlewares run by order, then by name")
    check_status("expose a trace target", conn.expose("traced", "GET", "/order/trace",
                                                      'import args from "args";\nreturn args.locals.trace;'), "OK")
    append = IMPORTS + 'next({locals: {trace: (args.locals.trace ?? "") + args.middleware.name + ";"}});'
    for name, order in (("zeta", 5), ("alpha", 5), ("first", -1)):
        check_status(f"save {name}", conn.save_middleware(name, "INGRESS", append, order=order,
                                                          match=under("/order")), "OK")
    reply = request("GET", f"{BASE}/order/trace")
    check("the trace is in execution order", reply.text() == "first;alpha;zeta;", f"got {reply.body!r}")
    listed = [entry.get("name") for entry in conn.list_middlewares().get("middlewares") or []]
    check("LIST_MIDDLEWARES shows the same order", listed.index("first") < listed.index("alpha")
          < listed.index("zeta"), f"got {listed}")
    cleanup(conn, "zeta", "alpha", "first")


def test_match_methods_prefix_and_entrypoints(conn: Conn):
    section("match narrows a middleware by method, path prefix and entrypoint name")
    check_status("expose a read", conn.expose("matchRead", "GET", "/match/items/{id}", "return 'read';"), "OK")
    check_status("expose a write", conn.expose("matchWrite", "POST", "/match/items", "return 'write';"), "OK")
    check_status("expose an archive", conn.expose("matchArchive", "GET", "/match-archive", "return 'archive';"),
                 "OK")
    check_status("block writes under /match", conn.save_middleware(
        "blockWrites", "INGRESS", IMPORTS + "reject(403);", match={"methods": ["post"], "pathPrefix": "/match"}),
        "OK")
    check("the write is blocked", request("POST", f"{BASE}/match/items").status == 403, "")
    check("the read is not", request("GET", f"{BASE}/match/items/i1").text() == "read", "")
    check("a sibling prefix is not covered", request("GET", f"{BASE}/match-archive").text() == "archive", "")
    check_status("narrow it to one entrypoint by name", conn.save_middleware(
        "blockWrites", "INGRESS", procedureName="blockWritesMw", match={"entrypoints": ["matchRead"]}), "OK")
    check("now the read is blocked", request("GET", f"{BASE}/match/items/i1").status == 403, "")
    check("and the write is served", request("POST", f"{BASE}/match/items").text() == "write", "")
    cleanup(conn, "blockWrites")


def test_exclude_makes_one_entrypoint_public(conn: Conn):
    section("match.exclude leaves one entrypoint of a guarded path public")
    check_status("expose a public listing", conn.expose("listOrders", "GET", "/shop/orders", "return [];"), "OK")
    check_status("expose a private read", conn.expose("getOrder", "GET", "/shop/orders/{id}", "return {};"), "OK")
    check_status("guard /shop but exclude listOrders", conn.save_middleware(
        "shopAuth", "INGRESS", AUTH, match={"pathPrefix": "/shop", "exclude": [{"entrypoints": ["listOrders"]}]}),
        "OK")
    check("the private read needs a token", request("GET", f"{BASE}/shop/orders/o1").status == 401, "")
    check("the listing is public", request("GET", f"{BASE}/shop/orders").status == 200, "")
    check_code("an empty exclude rule is refused", conn.save_middleware(
        "shopAuth", "INGRESS", procedureName="shopAuthMw", match={"pathPrefix": "/shop", "exclude": [{}]}),
        "ERROR", "400-49")
    check_status("save it again without the rule", conn.save_middleware(
        "shopAuth", "INGRESS", procedureName="shopAuthMw", match=under("/shop")), "OK")
    check("the listing needs a token now", request("GET", f"{BASE}/shop/orders").status == 401, "")
    cleanup(conn, "shopAuth")


def test_undecided_and_failed_middlewares(conn: Conn):
    section("A middleware that decides nothing, or throws, is 500 and leaks nothing")
    check_status("expose a target", conn.expose("strictTarget", "GET", "/strict/x", "return 'reached';"), "OK")
    check_status("save a silent middleware", conn.save_middleware("silent", "INGRESS", IMPORTS + "const x = 1;",
                                                                  match=under("/strict")), "OK")
    reply = request("GET", f"{BASE}/strict/x")
    check("deciding nothing is 500", reply.status == 500 and "reached" not in reply.text(), f"got {reply.body!r}")
    check_status("make it throw", conn.save_middleware("silent", "INGRESS",
                                                       IMPORTS + "throw new Error('very secret');",
                                                       match=under("/strict")), "OK")
    reply = request("GET", f"{BASE}/strict/x")
    check("a throw is 500", reply.status == 500, f"got {reply.status}")
    check("the body carries only a run id", set(reply.json()) == {"error", "runId"}
          and "secret" not in reply.text(), f"got {reply.body!r}")
    cleanup(conn, "silent")


def test_user_disabled_is_skipped_revoked_fails_closed(admin: Conn):
    section("A middleware the user disables is skipped; one whose definer is revoked fails closed")
    check_status("expose a target", admin.expose("closedTarget", "GET", "/closed/x", "return 'open';"), "OK")
    check_status("save a disabled blocker", admin.save_middleware(
        "disabledBlocker", "INGRESS", IMPORTS + "reject(403);", match=under("/closed"), enabled=False), "OK")
    check("a disabled middleware is skipped", request("GET", f"{BASE}/closed/x").text() == "open", "")
    check_status("create a limited definer", admin.send({
        "type": "CREATE_USER", "username": LIMITED, "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {PROJECT: "READ"}, "scriptPermissions": {PROJECT: "MANAGE"}}), "OK")
    with user_conn(LIMITED) as definer:
        check_status("the definer saves a pass-through guard", definer.save_middleware(
            "limitedGuard", "INGRESS", IMPORTS + "next();", match=under("/closed")), "OK")
    check("the guard lets requests through", request("GET", f"{BASE}/closed/x").text() == "open", "")
    check_status("revoke the definer's script grant", admin.send({
        "type": "CHANGE_PERMISSIONS", "username": LIMITED, "admin": False, "globalPermissions": [],
        "projectPermissions": {PROJECT: "READ"}, "collectionPermissions": {}, "scriptPermissions": {}}), "OK")
    stored = admin.middleware("limitedGuard")
    check("revoking disables it with a reason", stored.get("enabled") is False
          and "script RUN" in str(stored.get("disabledReason")), f"got {stored}")
    reply = request("GET", f"{BASE}/closed/x")
    check("the guarded route fails closed with 500, never 200", reply.status == 500, f"got {reply.status}")
    cleanup(admin, "disabledBlocker", "limitedGuard")
    check("deleting it opens the route again", request("GET", f"{BASE}/closed/x").text() == "open", "")


def test_inline_procedure_and_delete_guard(conn: Conn):
    section("An inline middleware procedure is an ordinary procedure, protected while referenced")
    check_status("save an inline middleware", conn.save_middleware(
        "guardKeeper", "EGRESS", IMPORTS + "next();", match=under("/keeper")), "OK")
    check_code("deleting its procedure is refused", conn.send({
        "type": "DELETE_PROCEDURE", "projectName": PROJECT, "name": "guardKeeperMw"}), "ERROR", "400-49")
    check_status("delete the middleware", conn.delete_middleware("guardKeeper"), "OK")
    check_status("deleting a missing middleware is OK", conn.delete_middleware("guardKeeper"), "OK")
    check_status("now the procedure can go", conn.send({
        "type": "DELETE_PROCEDURE", "projectName": PROJECT, "name": "guardKeeperMw"}), "OK")
    check_code("an unknown phase is 400-49", conn.save_middleware("bad", "BEFORE", IMPORTS + "next();"),
               "ERROR", "400-49")
    check_code("an unknown procedure is 404-8", conn.save_middleware("bad", "INGRESS", procedureName="missing"),
               "NOT_FOUND", "404-8")


def test_inline_procedure_version(conn: Conn):
    section("An inline middleware procedure's own ifVersion guards the stored procedure")
    old = IMPORTS + "next();"
    check_status("a procedure with the name exists", conn.send(
        {"type": "SAVE_PROCEDURE", "projectName": PROJECT, "name": "versionedMw", "script": old}), "OK")

    def guard(version):
        return conn.save_middleware("versioned", "EGRESS", match=under("/versioned"), ifVersion=0,
                                    procedure={"name": "versionedMw", "script": old + " // next", "ifVersion": version})

    refused = guard(0)
    check_code("both versions 0 -> 409-8", refused, "ERROR", "409-8")
    check("the message names the procedure", "procedure 'versionedMw' is at version 1" in refused.get("message", ""),
          f"got {refused}")
    names = [row.get("name") for row in conn.list_middlewares().get("middlewares") or []]
    check("no middleware was saved", "versioned" not in names, f"got {names}")
    saved = guard(1)
    check_status("the procedure's current version is accepted", saved, "OK")
    check("the procedure moved to its next version", saved.get("procedureVersion") == 2, f"got {saved}")
    check_status("delete the middleware", conn.delete_middleware("versioned"), "OK")


def test_auth_of_the_operations(admin: Conn):
    section("Saving needs script MANAGE, listing needs READ")
    check_status("create a reader", admin.send({
        "type": "CREATE_USER", "username": READER, "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {PROJECT: "READ"}}), "OK")
    check_status("create a runner", admin.send({
        "type": "CREATE_USER", "username": RUNNER, "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {PROJECT: "READ_WRITE"}, "scriptPermissions": {PROJECT: "RUN"}}), "OK")
    with user_conn(RUNNER) as runner:
        check_code("a RUN-only user cannot save", runner.save_middleware("nope", "INGRESS", IMPORTS + "next();"),
                   "FORBIDDEN", "403-1")
        check_code("nor delete", runner.delete_middleware("authFilter"), "FORBIDDEN", "403-1")
    with user_conn(READER) as reader:
        check_status("a READ user can list", reader.list_middlewares(), "OK")


def test_middlewares_survive_restart():
    section("Middlewares apply again after a restart")
    check("the auth filter still rejects", request("GET", f"{BASE}/auth/me").status == 401, "")
    check("and still passes a valid token", request("GET", f"{BASE}/auth/me",
                                                    headers={"Authorization": "Bearer tok1"}).status == 200, "")


def targeting(*targets, **criteria) -> dict:
    match = {"targets": list(targets)}
    match.update(criteria)
    return match


def test_header_arrays(conn: Conn):
    section("Header arrays: egress adds a second cookie, reject sends an array, ingress refuses one")
    check_status("expose a login setting one cookie", conn.expose("cookieLogin", "POST", "/cookies/login", (
        'return {status: 200, headers: {"set-cookie": "sid=abc; HttpOnly; Path=/"}, body: {ok: true}};')), "OK")
    check_status("an egress middleware adds a second cookie", conn.save_middleware("themeCookie", "EGRESS", IMPORTS + (
        'next({headers: {"set-cookie": [args.response.headers["set-cookie"], "theme=dark; Path=/"]}});'),
        match=under("/cookies")), "OK")
    reply = request("POST", f"{BASE}/cookies/login")
    check("egress adds a second cookie", reply.header_values.get("set-cookie") == [
        "sid=abc; HttpOnly; Path=/", "theme=dark; Path=/"], f"got {reply.header_values}")
    cleanup(conn, "themeCookie")
    check_status("expose a guarded page", conn.expose("cookieGuarded", "GET", "/cookies/page", "return 1;"), "OK")
    check_status("reject with a header array", conn.save_middleware("logout", "INGRESS", IMPORTS + (
        'reject(401, null, {"set-cookie": ["sid=; Max-Age=0; Path=/", "theme=; Max-Age=0; Path=/"]});'),
        match=under("/cookies/page")), "OK")
    reply = request("GET", f"{BASE}/cookies/page")
    check("reject with a header array sends both lines", reply.status == 401
          and len(reply.header_values.get("set-cookie", [])) == 2, f"got {reply.status} {reply.header_values}")
    cleanup(conn, "logout")
    check_status("an ingress middleware tries a request header array", conn.save_middleware(
        "ingressArray", "INGRESS", IMPORTS + 'next({headers: {"x-a": ["1", "2"]}});',
        match=under("/cookies/page")), "OK")
    reply = request("GET", f"{BASE}/cookies/page")
    check("ingress header array is a 500", reply.status == 500, f"got {reply.status}")
    row = conn.run_row(reply.json().get("runId", "")) if reply.status == 500 else {}
    check("a failed middleware run is recorded", row.get("kind") == "MIDDLEWARE" and row.get("outcome") == "error",
          f"got {row}")
    cleanup(conn, "ingressArray")


def setup_site(conn: Conn):
    section("Setup: a static site with an admin folder")
    for path, data in {"/public/app.js": b"console.log(1)", "/public/admin/index.html": b"<h1>admin</h1>"}.items():
        check_status(f"write {path}", conn.write_file(path, data), "OK")
    check_status("mount it under /site", conn.save_mount("site", "/site", "/public"), "OK")


def test_targets_default_to_entrypoints(conn: Conn):
    section("A middleware without targets doesn't wrap files or unrouted paths")
    check_status("save a match-everything middleware", conn.save_middleware(
        "teapot", "INGRESS", IMPORTS + 'reject(418, "teapot");'), "OK")
    check("a file is still served", request("GET", f"{BASE}/site/app.js").status == 200, "")
    check("an unknown path is still the server's 404", request("GET", f"{BASE}/nowhere").status == 404, "")
    cleanup(conn, "teapot")


def test_file_middleware_guards_a_folder(conn: Conn):
    section("A FILE middleware guards a folder of static files")
    check_status("save the guard", conn.save_middleware("adminOnly", "INGRESS", IMPORTS + (
        'const sid = /(?:^|;\\s*)sid=([^;]+)/.exec(args.headers.cookie ?? "")?.[1];\n'
        f'const session = sid === undefined ? null : db.findById(db.name, "{SESSIONS}", sid);\n'
        'if (session === null) { reject(401, {error: "login"}); } else { next(); }'),
        match=targeting("FILE", pathPrefix="/site/admin")), "OK")
    check("without a session the folder is 401", request("GET", f"{BASE}/site/admin/index.html").status == 401, "")
    reply = request("GET", f"{BASE}/site/admin/index.html", headers={"Cookie": "sid=tok1"})
    check("with one it is served", reply.status == 200 and reply.body == b"<h1>admin</h1>",
          f"got {reply.status} {reply.body!r}")
    check("a percent-encoded name can't step around it",
          request("GET", f"{BASE}/site/%61dmin/index.html").status == 401, "")
    check("files outside the folder are untouched", request("GET", f"{BASE}/site/app.js").status == 200, "")
    cleanup(conn, "adminOnly")


def test_cors_preflight_on_every_route(conn: Conn):
    section("One ingress middleware answers CORS preflights on routes without an OPTIONS entrypoint")
    check_status("expose two routes", conn.expose("corsOrder", "GET", "/cors/orders/{id}", "return {id: 1};"), "OK")
    check_status("and another", conn.expose("corsItem", "PUT", "/cors/items/{id}", "return {ok: true};"), "OK")
    check_status("save the preflight middleware", conn.save_middleware("corsPreflight", "INGRESS", IMPORTS + (
        'reject(204, null, {"access-control-allow-origin": "*", "access-control-allow-methods": "GET, PUT",'
        ' "access-control-allow-headers": "authorization, content-type", "access-control-max-age": "86400"});'),
        order=-100, match=targeting("ENTRYPOINT", "UNROUTED", methods=["OPTIONS"])), "OK")
    check_status("save the response headers middleware", conn.save_middleware("corsHeaders", "EGRESS", IMPORTS + (
        'next({headers: {"access-control-allow-origin": "*"}});'), match=targeting("ENTRYPOINT", "UNROUTED")), "OK")
    preflight_headers = {"Origin": "https://app.example.com", "Access-Control-Request-Method": "PUT"}
    for path in ("/cors/orders/o1", "/cors/items/i1"):
        reply = request("OPTIONS", f"{BASE}{path}", headers=preflight_headers)
        check(f"the preflight to {path} is answered", reply.status == 204
              and reply.headers.get("access-control-allow-origin") == "*"
              and reply.headers.get("access-control-allow-methods") == "GET, PUT", f"got {reply.status} {reply.headers}")
    reply = request("PUT", f"{BASE}/cors/items/i1", body={"a": 1}, headers={"Origin": "https://app.example.com"})
    check("a real call carries the CORS header", reply.status == 200
          and reply.headers.get("access-control-allow-origin") == "*", f"got {reply.status} {reply.headers}")
    cleanup(conn, "corsPreflight", "corsHeaders")


def test_custom_not_found_page(conn: Conn):
    section("An egress UNROUTED middleware replaces the body of an unknown path's 404")
    check_status("save the page", conn.save_middleware("notFoundPage", "EGRESS", IMPORTS + (
        'next({body: "<h1>Not found</h1>", headers: {"content-type": "text/html"}});'),
        match=targeting("UNROUTED", methods=["GET"])), "OK")
    reply = request("GET", f"{BASE}/nowhere/at/all")
    check("it is still 404", reply.status == 404, f"got {reply.status}")
    check("with the custom page", reply.text() == "<h1>Not found</h1>"
          and reply.headers.get("content-type") == "text/html", f"got {reply.headers} {reply.body!r}")
    check("a route answers as before", request("GET", f"{BASE}/cors/orders/o1").status == 200, "")
    cleanup(conn, "notFoundPage")


def test_access_log_sees_files(conn: Conn):
    section("An egress middleware with every target logs files and unrouted paths too")
    check_status("save the access log", conn.save_middleware("everyRequest", "EGRESS", IMPORTS + (
        f'db.save(db.name, "{ACCESS_LOG}", {{_id: "every-" + args.target.kind, path: args.path,'
        ' name: args.target.name, entrypoint: args.entrypoint, status: args.response.status});\nnext();'),
        match=targeting("ENTRYPOINT", "FILE", "UNROUTED")), "OK")
    request("GET", f"{BASE}/site/app.js")
    request("GET", f"{BASE}/nowhere")
    request("GET", f"{BASE}/cors/orders/o1")
    file_row = conn.find(ACCESS_LOG, "every-FILE")
    check("the file request is logged", file_row.get("path") == "/site/app.js" and file_row.get("name") == "site"
          and file_row.get("entrypoint") is None and file_row.get("status") == 200, f"got {file_row}")
    unrouted = conn.find(ACCESS_LOG, "every-UNROUTED")
    check("the unrouted request is logged", unrouted.get("status") == 404 and unrouted.get("name") is None,
          f"got {unrouted}")
    entrypoint = conn.find(ACCESS_LOG, "every-ENTRYPOINT")
    check("the entrypoint request is logged", entrypoint.get("name") == "corsOrder"
          and entrypoint.get("entrypoint") == "corsOrder", f"got {entrypoint}")
    cleanup(conn, "everyRequest")


def test_failing_file_middleware(conn: Conn):
    section("A failing FILE middleware is a 500 with its run in history")
    check_status("save a failing guard", conn.save_middleware("brokenGuard", "INGRESS", IMPORTS + (
        "throw new Error('guard secret');"), match=targeting("FILE")), "OK")
    reply = request("GET", f"{BASE}/site/app.js")
    check("the file answers 500", reply.status == 500 and "guard secret" not in reply.text(),
          f"got {reply.status} {reply.body!r}")
    row = conn.run_row(reply.json().get("runId", "")) if reply.status == 500 else {}
    check("its run is recorded", row.get("kind") == "MIDDLEWARE" and "guard secret" in (row.get("errorMessage") or ""),
          f"got {row}")
    cleanup(conn, "brokenGuard")


def test_targets_validation(conn: Conn):
    section("targets validation")
    check_code("an unknown target is 400-49", conn.save_middleware(
        "badTarget", "INGRESS", IMPORTS + "next();", match=targeting("FILES")), "ERROR", "400-49")
    check_code("an empty targets is 400-49", conn.save_middleware(
        "badTarget", "INGRESS", IMPORTS + "next();", match={"targets": []}), "ERROR", "400-49")
    check_code("entrypoint names with FILE is 400-49", conn.save_middleware(
        "badTarget", "INGRESS", IMPORTS + "next();", match=targeting("FILE", entrypoints=["corsOrder"])),
        "ERROR", "400-49")
    check_status("an exclude rule with only targets is fine", conn.save_middleware(
        "goodTarget", "INGRESS", IMPORTS + "next();",
        match=targeting("FILE", "UNROUTED", exclude=[{"targets": ["FILE"]}])), "OK")
    listed = conn.middleware("goodTarget").get("match", {})
    check("LIST_MIDDLEWARES echoes the targets", listed.get("targets") == ["FILE", "UNROUTED"]
          and listed.get("exclude") == [{"targets": ["FILE"]}], f"got {listed}")
    cleanup(conn, "goodTarget")


def test_history_rows_when_kind_enabled(conn: Conn):
    section("Middleware runs are recorded when MIDDLEWARE is a history kind")
    request("GET", f"{BASE}/auth/me", headers={"Authorization": "Bearer tok1"})

    def rows():
        response = conn.send({"type": "AGGREGATE", "projectName": PROJECT, "collectionName": "script_runs",
                              "aggregationSteps": [{"type": "SORT", "fieldName": "startedAt", "ascending": False}]})
        results = response.get("results") or []
        kinds = {row.get("kind") for row in results}
        return results if {"MIDDLEWARE", "ENTRYPOINT"} <= kinds else None

    found = bu.wait_until(rows, 20, 0.3) or []
    middleware_rows = [row for row in found if row.get("kind") == "MIDDLEWARE"]
    check("a MIDDLEWARE row is written beside the ENTRYPOINT one", bool(middleware_rows), "no MIDDLEWARE row")
    if middleware_rows:
        check("naming the middleware and its procedure", middleware_rows[0].get("name") == "authFilter"
              and middleware_rows[0].get("procedure") == "authFilterMw", f"got {middleware_rows[0]}")


def client(cwd: str, *args, stdin: bytes = b""):
    command = ["java", "-jar", bu.JAR_PATH, *args, "--port", str(PORT), "--password", bu.PASSWORD]
    return subprocess.run(command, input=stdin, capture_output=True, cwd=cwd, timeout=CLIENT_TIMEOUT_S)


def test_dump_restore_round_trip(proc, log_path: str):
    section("--dump and --restore carry the middlewares into a fresh server")
    scratch = tempfile.mkdtemp(prefix="mpp-middleware-client-")
    dumped = client(scratch, "--dump", "--projects", PROJECT)
    check("--dump exits 0", dumped.returncode == 0, dumped.stderr.decode())
    check("the dump holds SAVE_MIDDLEWARE", b"SAVE_MIDDLEWARE" in dumped.stdout, "")
    bu.stop_server(proc)
    fresh = tempfile.mkdtemp(prefix="mpp-middleware-restore-")
    write_config(fresh)
    proc = bu.start_server(fresh, log_path)
    restored = client(scratch, "--restore", stdin=dumped.stdout)
    check("--restore exits 0", restored.returncode == 0, restored.stderr.decode())
    with admin_conn() as conn:
        check("the auth filter is listed", conn.middleware("authFilter").get("phase") == "INGRESS",
              f"got {conn.middleware('authFilter')}")
    check("and applies on the restored server", request("GET", f"{BASE}/auth/me").status == 401, "")
    check("with the restored session data", request("GET", f"{BASE}/auth/me",
                                                    headers={"Authorization": "Bearer tok1"}).status == 200, "")
    return proc


def restart(proc, work_dir: str, log_path: str, **overrides):
    bu.stop_server(proc)
    write_config(work_dir, **overrides)
    return bu.start_server(work_dir, log_path)


def main():
    bu.banner("HTTP middlewares test suite")
    bu.require_jar()
    if bu.port_open() or HTTP.port_open():
        print(f"port {PORT} or {HTTP_PORT} is already in use", file=sys.stderr)
        sys.exit(1)
    work_dir = tempfile.mkdtemp(prefix="mpp-middleware-test-")
    log_path = os.path.join(work_dir, "server.out")
    proc = None
    try:
        print(f"work dir: {work_dir}")
        write_config(work_dir)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            setup_data(conn)
            test_ingress_rewrites_request(conn)
            test_egress_rewrites_response(conn)
            test_ingress_rewrites_a_binary_body(conn)
            test_egress_replaces_the_reply_with_bytes(conn)
            test_bad_change_is_500(conn, log_path)
            test_auth_filter_rejects_and_passes(conn)
            test_a_live_entrypoint_behind_the_auth_filter(conn)
            test_cache_hit_short_circuits(conn)
            test_egress_sees_ingress_rejects_and_target_failures(conn)
            test_order_and_ties(conn)
            test_match_methods_prefix_and_entrypoints(conn)
            test_exclude_makes_one_entrypoint_public(conn)
            test_undecided_and_failed_middlewares(conn)
            test_user_disabled_is_skipped_revoked_fails_closed(conn)
            test_inline_procedure_and_delete_guard(conn)
            test_inline_procedure_version(conn)
            test_auth_of_the_operations(conn)
            test_header_arrays(conn)
            setup_site(conn)
            test_targets_default_to_entrypoints(conn)
            test_file_middleware_guards_a_folder(conn)
            test_cors_preflight_on_every_route(conn)
            test_custom_not_found_page(conn)
            test_access_log_sees_files(conn)
            test_failing_file_middleware(conn)
            test_targets_validation(conn)

        proc = restart(proc, work_dir, log_path, scriptRunHistoryKinds="ENTRYPOINT,MIDDLEWARE")
        test_middlewares_survive_restart()
        with admin_conn() as conn:
            test_history_rows_when_kind_enabled(conn)

        proc = test_dump_restore_round_trip(proc, log_path)
    except Exception as exc:  # noqa: BLE001
        print(f"\nunexpected failure: {exc}", file=sys.stderr)
        bu.dump_log(log_path)
        bu.record_failure()
    finally:
        bu.stop_server(proc)

    bu.summary(on_failure=lambda: bu.dump_log(log_path))


if __name__ == "__main__":
    main()
