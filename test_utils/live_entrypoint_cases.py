import json

import base_utils as bu
import http_utils as hu
from base_utils import check, check_code, check_status, section

LIVE_READER = "live_reader"
LIVE_MANAGER = "live_manager"
DROPPED = "live_dropped"
WHILE_ENDED = "the stream's while query no longer matches"
CLOSED_BY_OPERATOR = "closed by an operator"
HEARTBEAT_S = 3.0
QUIET_S = 1.5


class Live:
    def __init__(self, conn, user_conn, host: str, http_port: int, project: str, coll: str, password: str):
        self.conn = conn
        self.user_conn = user_conn
        self.host = host
        self.http_port = http_port
        self.project = project
        self.coll = coll
        self.password = password

    def open(self, path: str, headers=None) -> hu.SseStream:
        return hu.SseStream(self.host, self.http_port, f"/{self.project}{path}", headers)

    def expose(self, name: str, path: str, body: str, method: str = "GET", live: bool = True) -> dict:
        script = 'import args from "args";\nimport { stream } from "live";\n' + body
        return self.conn.send({"type": "SAVE_ENTRYPOINT", "projectName": self.project, "name": name,
                               "method": method, "path": path, "live": live,
                               "procedure": {"name": name, "script": script}})

    def save(self, doc_id: str, coll: str | None = None, **fields) -> dict:
        return self.conn.send({"type": "SAVE", "projectName": self.project, "collectionName": coll or self.coll,
                               "object": {"_id": doc_id, **fields}})

    def delete(self, doc_id: str) -> dict:
        return self.conn.send({"type": "DELETE", "projectName": self.project, "collectionName": self.coll,
                               "_id": doc_id})

    def by_id(self, doc_id: str, coll: str | None = None) -> str:
        return (f'{{collection: "{coll or self.coll}", steps: [{{type: "FILTER", operator: '
                f'{{fieldOperatorType: "EQUALS", field: "_id", value: "{doc_id}"}}}}]}}')

    def run_row(self, run_id: str) -> dict:
        def found():
            return self.conn.send({"type": "FIND_BY_ID", "projectName": self.project, "collectionName": "script_runs",
                                   "_id": run_id}).get("object") or None

        return bu.wait_until(found, 20, 0.3) or {}

    def close_streams(self, conn, entrypoint: str | None = None, project: str | None = "__default__") -> dict:
        payload = {"type": "CLOSE_LIVE_STREAMS"}
        if project:
            payload["projectName"] = self.project if project == "__default__" else project
        if entrypoint:
            payload["entrypointName"] = entrypoint
        return conn.send(payload)

    def project_stats(self, conn) -> dict:
        projects = conn.send({"type": "GET_PROJECT_STATS"}).get("stats", {}).get("projects", [])
        return next((p for p in projects if p.get("name") == self.project), {})

    def open_count(self) -> int:
        return self.project_stats(self.conn).get("liveStreams", {}).get("open", -1)


def run(conn, user_conn, host: str, http_port: int, project: str, coll: str, password: str):
    live = Live(conn, user_conn, host, http_port, project, coll, password)
    create_users(live)
    test_saving_and_listing(live)
    test_first_event_and_changes(live)
    test_named_queries(live)
    test_last_event_id(live)
    test_a_procedure_that_does_not_stream(live)
    test_a_query_reads_only_its_own_project(live)
    test_a_non_live_entrypoint_cannot_import_live(live)
    test_while(live)
    test_a_dropped_collection_ends_the_stream(live)
    test_a_redeploy_closes_the_stream(live)
    test_a_closed_tab_is_released(live)
    test_the_project_cap(live)
    test_the_live_streams_quota(live)
    test_close_live_streams(live)
    test_stats(live)
    check("every stream is released at the end", bu.wait_until(lambda: live.open_count() == 0, 10),
          f"open {live.open_count()}")


def create_users(live: Live):
    section("Live entrypoints: users")
    check_status("create a reader", live.conn.send({
        "type": "CREATE_USER", "username": LIVE_READER, "password": live.password, "admin": False,
        "projectPermissions": {live.project: "READ"}}), "OK")
    check_status("create a manager", live.conn.send({
        "type": "CREATE_USER", "username": LIVE_MANAGER, "password": live.password, "admin": False,
        "projectPermissions": {live.project: "READ"}, "scriptPermissions": {live.project: "MANAGE"}}), "OK")


def test_saving_and_listing(live: Live):
    section("Live entrypoints: saving and listing")
    check_code("a live POST is refused", live.expose("livePost", "/live-post", "return 1;", method="POST"),
               "ERROR", "400-46")
    check_status("a live GET saves", live.expose("orderLive", "/orders/{id}/live",
                                                 f"stream({live.by_id('o-live')});"), "OK")
    listed = {e["name"]: e for e in live.conn.send({"type": "LIST_ENTRYPOINTS", "projectName": live.project})
              .get("entrypoints", [])}
    check("LIST_ENTRYPOINTS shows live", listed.get("orderLive", {}).get("live") is True, f"got {listed}")


def test_first_event_and_changes(live: Live):
    section("Live entrypoints: the first event and every change")
    live.save("o-live", status="paid")
    with live.open("/orders/o-live/live") as stream:
        check("it answers 200 text/event-stream", stream.status == 200
              and stream.headers.get("content-type") == "text/event-stream; charset=utf-8",
              f"got {stream.status} {stream.headers}")
        first = stream.next_event()
        check("the first event holds the current result", first is not None and first["data"][0]["status"] == "paid",
              f"got {first}")
        check("a retry delay came first", stream.retry is not None and stream.retry >= 3000, f"got {stream.retry}")
        check("an unnamed query sends message events with a name.hash id",
              first is not None and first["event"] == "message" and first["id"].startswith("message."),
              f"got {first}")
        live.save("o-live", status="shipped")
        changed = stream.next_event()
        check("a change pushes one event", changed is not None and changed["data"][0]["status"] == "shipped",
              f"got {changed}")
        live.save("o-live", status="shipped")
        check("an unchanged result pushes nothing", stream.next_event(QUIET_S) is None, "")


def test_named_queries(live: Live):
    section("Live entrypoints: named queries")
    live.save("n-a", kind="a")
    live.save("n-b", kind="b")
    check_status("expose two named queries",
                 live.expose("pair", "/pair", f"stream({{first: {live.by_id('n-a')}, second: {live.by_id('n-b')}}});"),
                 "OK")
    with live.open("/pair") as stream:
        events = {}
        for _ in range(2):
            event = stream.next_event()
            if event:
                events[event["event"]] = event["data"]
        check("each name is its own event type", events.get("first", [{}])[0].get("_id") == "n-a"
              and events.get("second", [{}])[0].get("_id") == "n-b", f"got {events}")


def test_last_event_id(live: Live):
    section("Live entrypoints: reconnecting with Last-Event-ID")
    live.save("resume", status="old")
    check_status("expose", live.expose("resume", "/resume", f"stream({live.by_id('resume')});"), "OK")
    with live.open("/resume") as stream:
        first = stream.next_event()
    with live.open("/resume", {"Last-Event-ID": first["id"]}) as again:
        check("an unchanged result is not sent again", again.next_event(QUIET_S) is None, "")
        live.save("resume", status="new")
        changed = again.next_event()
        check("the next change still arrives", changed is not None and changed["data"][0]["status"] == "new",
              f"got {changed}")


def test_a_procedure_that_does_not_stream(live: Live):
    section("Live entrypoints: a procedure that never calls stream()")
    check_status("expose", live.expose("refuse", "/refuse", 'return {status: 401, body: {error: "sign in"}};'), "OK")
    with live.open("/refuse") as stream:
        check("it answers its own envelope", stream.status == 401 and b"sign in" in stream.body,
              f"got {stream.status} {stream.body!r}")


def test_a_query_reads_only_its_own_project(live: Live):
    section("Live entrypoints: a query reads only the entrypoint's project, and is validated like db.aggregate")
    check_status("expose one reading admin/users", live.expose(
        "adminUsers", "/admin-users", 'stream({project: "admin", collection: "users", steps: []});'), "OK")
    with live.open("/admin-users") as stream:
        check("it answers 500 and streams nothing", stream.status == 500
              and not stream.headers.get("content-type", "").startswith("text/event-stream"), f"got {stream.status}")
        run_id = json.loads(stream.body or b"{}").get("runId", "")
    row = live.run_row(run_id)
    check("its runId finds a LiveStreamRefused row naming the refusal", row.get("outcome") == "error"
          and row.get("errorName") == "LiveStreamRefused"
          and "may only read project" in (row.get("errorMessage") or ""), f"got {row}")
    check_status("expose one with a malformed step", live.expose(
        "badSort", "/bad-sort", f'stream({{collection: "{live.coll}", steps: [{{type: "SORT"}}]}});'), "OK")
    with live.open("/bad-sort") as stream:
        check("it answers 500", stream.status == 500, f"got {stream.status}")


def test_a_non_live_entrypoint_cannot_import_live(live: Live):
    section("Live entrypoints: the live module needs a live entrypoint")
    check_status("expose a plain one", live.expose("plainLive", "/plain-live", "return 1;", live=False), "OK")
    with live.open("/plain-live") as stream:
        check("importing live fails with 500", stream.status == 500, f"got {stream.status}")


def test_while(live: Live):
    section("Live entrypoints: while")
    live.save("session-1", user="u")
    live.save("watched", value=1)
    check_status("expose", live.expose("guarded", "/guarded/{session}",
                                       f"stream({live.by_id('watched')}, {{while: {{collection: \"{live.coll}\", "
                                       f"steps: [{{type: \"FILTER\", operator: {{fieldOperatorType: \"EQUALS\", "
                                       f"field: \"_id\", value: args.pathParams.session}}}}]}}}});"), "OK")
    with live.open("/guarded/session-1") as stream:
        check("data flows while the session exists", stream.next_event() is not None, "")
        live.delete("session-1")
        end = stream.next_event()
        check("deleting the session sends end with the while reason",
              end is not None and end["event"] == "end" and end["data"].get("reason") == WHILE_ENDED,
              f"got {end}")
        check("and the connection closes", stream.wait_closed(), "")
    with live.open("/guarded/no-session") as stream:
        end = stream.next_event()
        check("a missing session ends at once without sending data",
              end is not None and end["event"] == "end" and end["data"].get("reason") == WHILE_ENDED, f"got {end}")
        check("and the connection closes", stream.wait_closed(), "")


def test_a_dropped_collection_ends_the_stream(live: Live):
    section("Live entrypoints: dropping a collection")
    check_status("create a collection", live.conn.send({"type": "CREATE_COLLECTION", "projectName": live.project,
                                                         "collectionName": DROPPED}), "OK")
    live.save("d1", coll=DROPPED)
    check_status("expose", live.expose("dropped", "/dropped", f"stream({live.by_id('d1', DROPPED)});"), "OK")
    with live.open("/dropped") as stream:
        check("data flows", stream.next_event() is not None, "")
        check_status("drop it", live.conn.send({"type": "DROP_COLLECTION", "projectName": live.project,
                                                "collectionName": DROPPED}), "OK")
        end = stream.next_event()
        check("end names the drop", end is not None and end["event"] == "end"
              and "dropped" in end["data"].get("reason", ""), f"got {end}")
        check("and the connection closes", stream.wait_closed(), "")


def test_a_redeploy_closes_the_stream(live: Live):
    section("Live entrypoints: saving the procedure again")
    check_status("expose", live.expose("deploy", "/deploy", f"stream({live.by_id('watched')});"), "OK")
    with live.open("/deploy") as stream:
        stream.next_event()
        check_status("save it again", live.expose("deploy", "/deploy", f"stream({live.by_id('o-live')});"), "OK")
        check("the stream closes within a heartbeat", stream.wait_closed(HEARTBEAT_S * 3), "")
        check("without an end event", stream.next_event(0.1) is None, "")


def test_a_closed_tab_is_released(live: Live):
    section("Live entrypoints: a closed tab")
    stream = live.open("/orders/o-live/live")
    stream.next_event()
    check("the stream is counted", live.open_count() >= 1, f"open {live.open_count()}")
    stream.close()
    check("closing the socket releases it well before a heartbeat",
          bu.wait_until(lambda: live.open_count() == 0, HEARTBEAT_S / 2, 0.1), f"open {live.open_count()}")


def test_the_project_cap(live: Live):
    section("Live entrypoints: liveMaxStreamsPerProject")
    first = live.open("/orders/o-live/live")
    second = live.open("/orders/o-live/live")
    try:
        with live.open("/orders/o-live/live") as third:
            check("the stream past the cap is 503 with Retry-After",
                  third.status == 503 and "retry-after" in third.headers, f"got {third.status} {third.headers}")
    finally:
        first.close()
        second.close()
    check("the cap frees up", bu.wait_until(lambda: live.open_count() == 0, 10), "")


def set_live_quota(live: Live, value) -> dict:
    return live.conn.send({"type": "SET_PROJECT_QUOTAS", "projectName": live.project,
                           "quotas": {"liveStreams": value}})


def test_the_live_streams_quota(live: Live):
    section("Live entrypoints: the project's liveStreams quota")
    check_status("lower the project's liveStreams quota to 1", set_live_quota(live, 1), "OK")
    try:
        with live.open("/orders/o-live/live") as first:
            check("the first stream opens", first.status == 200 and first.next_event() is not None,
                  f"got {first.status}")
            quota = live.project_stats(live.conn).get("quotas", {}).get("liveStreams", {})
            check("the stats count it against the quota", quota.get("used") == 1 and quota.get("limit") == 1,
                  f"got {quota}")
            with live.open("/orders/o-live/live") as second:
                body = json.loads(second.body or b"{}")
                check("the stream past the quota is 503 with Retry-After and the reason",
                      second.status == 503 and "retry-after" in second.headers
                      and "maximum number of live streams open (1)" in body.get("error", ""),
                      f"got {second.status} {second.headers} {body}")
        check("closing the first frees the slot", bu.wait_until(lambda: live.open_count() == 0, 10), "")
        with live.open("/orders/o-live/live") as again:
            check("a new stream opens under the quota", again.status == 200, f"got {again.status}")
    finally:
        check_status("put liveStreams back to the default", set_live_quota(live, None), "OK")
    first = live.open("/orders/o-live/live")
    try:
        with live.open("/orders/o-live/live") as second:
            check("back at the default, a second stream opens", second.status == 200, f"got {second.status}")
    finally:
        first.close()
    check("the default frees up too", bu.wait_until(lambda: live.open_count() == 0, 10), "")


def test_close_live_streams(live: Live):
    section("CLOSE_LIVE_STREAMS")
    with live.open("/orders/o-live/live") as orders, live.open("/pair") as pair:
        orders.next_event()
        pair.next_event()
        pair.next_event()
        with live.user_conn(LIVE_READER) as reader:
            check_code("a reader may not close", live.close_streams(reader, "orderLive"), "FORBIDDEN", "403-1")
        with live.user_conn(LIVE_MANAGER) as manager:
            closed = live.close_streams(manager, "orderLive")
            check("a manager closes one entrypoint's streams", closed.get("closed") == 1, f"got {closed}")
            check_code("but not without a project", live.close_streams(manager, project=None), "FORBIDDEN", "403-1")
        end = orders.next_event()
        check("its stream gets end with the operator reason",
              end is not None and end["event"] == "end" and end["data"].get("reason") == CLOSED_BY_OPERATOR,
              f"got {end}")
        check("the other entrypoint's stream stays", pair.next_event(QUIET_S) is None and not pair.closed, "")
        check("an unknown entrypoint closes nothing", live.close_streams(live.conn, "noSuchOne").get("closed") == 0,
              "")
        check_code("an unknown project is 404", live.close_streams(live.conn, project="noSuchProject"),
                   "NOT_FOUND", "404-4")
        closed = live.close_streams(live.conn)
        check("the project's streams close", closed.get("closed") == 1, f"got {closed}")
        check("and that stream ends too", pair.wait_closed(), "")
    with live.open("/orders/o-live/live") as reopened:
        check("a new GET opens again", reopened.next_event() is not None, "")


def test_stats(live: Live):
    section("Live entrypoints: GET_PROJECT_STATS")
    with live.open("/orders/o-live/live") as stream:
        stream.next_event()
        with live.user_conn(LIVE_MANAGER) as manager:
            stats = live.project_stats(manager).get("liveStreams")
            check("a manager sees the open streams per entrypoint",
                  stats == {"open": 1, "entrypoints": [{"name": "orderLive", "open": 1}]}, f"got {stats}")
        with live.user_conn(LIVE_READER) as reader:
            check("a reader does not", "liveStreams" not in live.project_stats(reader), "")
        node = live.conn.send({"type": "GET_PROJECT_STATS"}).get("stats", {}).get("liveStreams", {})
        check("an admin sees the node's streams", node.get("open") == 1 and "capacity" in node, f"got {node}")
