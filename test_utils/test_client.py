import gzip
import json
import os
import subprocess
import sys
import tempfile
from typing import Any

import base_utils as bu
import client_dump_file_cases as dump_file_cases
import client_push_test_cases as push_cases
import client_resource_cases as resource_cases
import client_snapshot_cases as snapshots
import client_upload_cases as upload_cases
import format_version_cases as formats
from base_utils import Conn, check, check_status, section

HOST = "127.0.0.1"
SOURCE_PORT = int(os.environ.get("CLIENT_TEST_PORT", "9446"))
TARGET_PORT = int(os.environ.get("CLIENT_TEST_RESTORE_PORT", "9447"))
SHOP = "client_shop"
CRM = "client_crm"
ORDERS = "orders"
ITEMS = "items"
FIRED = "fired"
LEADS = "leads"
NOTES = "notes"
NOTE_COUNT = 2400
ORDER_COUNT = 2500
CLIENT_TIMEOUT_S = 300

bu.configure(host=HOST, port=SOURCE_PORT)

LIB_SOURCE = "export const factor = 2;"
NORMALIZER_SOURCE = ("import { factor } from 'procedures/lib';"
                     " export default (doc) => ({ ...doc, total: doc.qty * factor });")
NOTIFIER_SOURCE = ("import db from 'db'; import args from 'args';"
                   " db.save(db.name, '" + FIRED + "', { _id: 'fired-' + args.id }); return 'ok';")
ROLLUP_SOURCE = "import args from 'args'; return args.limit;"


COLD_RUNNER_TRIGGER_TIMEOUT_MS = 5000
NOTIFY_TIMEOUT_MS = 15000


def write_config(work_dir: str, port: int, **extra):
    settings = {"schedulesEnabled": True, **extra}
    bu.write_config(work_dir, port, scriptsEnabled=True, triggersEnabled=True,
                    beforeTriggerTimeoutMs=COLD_RUNNER_TRIGGER_TIMEOUT_MS,
                    scriptRunHistoryKinds="RUN_SCRIPT,CALL_PROCEDURE,TRIGGER,SCHEDULE", **settings)


def client(cwd: str, *args, port: int = SOURCE_PORT, stdin: bytes = b"", password: str | None = bu.PASSWORD):
    command = ["java", "-jar", bu.JAR_PATH, *args, "--port", str(port)]
    if password is not None:
        command += ["--password", password]
    return subprocess.run(command, check=False, input=stdin, capture_output=True, cwd=cwd, timeout=CLIENT_TIMEOUT_S)


def admin(port: int) -> Conn:
    return Conn.authenticated(port=port)


def send(port: int, payload: dict) -> dict:
    with admin(port) as conn:
        reply = conn.send(payload)
    return reply


def documents_of(conn: Conn, project: str, coll: str) -> list:
    response = conn.send({"type": "AGGREGATE", "project": project, "collection": coll, "pipeline": []})
    return sorted(json.dumps(doc, sort_keys=True) for doc in response.get("results") or [])


def snapshot(port: int, skip_documents=()) -> dict:
    with admin(port) as conn:
        state = {}
        projects = sorted(conn.send({"type": "LIST_PROJECTS"}).get("projects") or [])
        stats = conn.send({"type": "GET_PROJECT_STATS"}).get("stats", {}).get("projects", [])
        indexes = {(project["name"], coll["name"]): sorted(coll.get("indexes", [])) for project in stats
                   for coll in project.get("collections", [])}
        for project in projects:
            listed = conn.send({"type": "LIST_COLLECTIONS", "project": project}).get("collections") or []
            collections: list[str] = sorted(str(name) for name in listed)
            entry: dict[str, Any] = {"collections": collections, "documents": {}, "schemas": {}, "indexes": {}}
            for coll in collections:
                if (project, coll) not in skip_documents and coll != "script_runs":
                    entry["documents"][coll] = documents_of(conn, project, coll)
                entry["schemas"][coll] = conn.send({"type": "GET_SCHEMA", "project": project,
                                                    "collection": coll}).get("schema")
                entry["indexes"][coll] = indexes.get((project, coll), [])
            procedures = conn.send({"type": "LIST_PROCEDURES", "project": project, "includeSource": True})
            entry["procedures"] = sorted((p["name"], p.get("source"), p.get("enabled"))
                                         for p in procedures.get("procedures") or [])
            triggers = conn.send({"type": "LIST_TRIGGERS", "project": project}).get("triggers") or []
            entry["triggers"] = sorted(json.dumps({key: t.get(key) for key in (
                "collection", "name", "events", "procedureName", "mode", "timing", "allowCascade", "timeoutMs",
                "enabled")},
                sort_keys=True) for t in triggers if t.get("collection") != "script_runs")
            schedules = conn.send({"type": "LIST_SCHEDULES", "project": project, "includeArgs": True})
            entry["schedules"] = sorted(json.dumps({key: s.get(key) for key in (
                "name", "procedureName", "cron", "intervalMs", "args", "timeoutMs", "enabled")}, sort_keys=True)
                for s in schedules.get("schedules") or [])
            entrypoints = conn.send({"type": "LIST_ENTRYPOINTS", "project": project}).get("entrypoints") or []
            entry["entrypoints"] = sorted(json.dumps({key: e.get(key) for key in (
                "name", "method", "path", "procedureName", "timeoutMs", "description", "enabled")}, sort_keys=True)
                for e in entrypoints)
            state[project] = entry
    return state


def user_view(state: dict) -> dict:
    view = {}
    for project, entry in state.items():
        copy = dict(entry)
        copy["collections"] = [coll for coll in entry["collections"] if coll != "script_runs"]
        copy["schemas"] = {coll: schema for coll, schema in entry["schemas"].items() if coll != "script_runs"}
        copy["indexes"] = {coll: idx for coll, idx in entry["indexes"].items() if coll != "script_runs"}
        view[project] = copy
    return view


def order(i: int) -> dict:
    return {"_id": f"o{i}", "qty": i % 17, "customer": f"c{i % 40}",
            "at": f"#datetime(2026-01-{i % 28 + 1:02d}T10:00:00)",
            "where": f"#geo({i % 80}.5,{i % 170}.25)", "embedding": f"#vector(0.{i % 9 + 1},0.5,0.25)",
            "nested": {"tags": ["a", str(i)], "meta": {"n": i}}}


def seed_source():
    section("Seed the source server")
    with admin(SOURCE_PORT) as c:
        for project in (SHOP, CRM):
            check_status(f"create {project}", c.send({"type": "CREATE_PROJECT", "project": project}), "OK")
        for coll in (ORDERS, ITEMS, FIRED):
            check_status(f"create {SHOP}.{coll}", c.send({"type": "CREATE_COLLECTION", "project": SHOP,
                                                         "collection": coll}), "OK")
        check_status("create crm.leads", c.send({"type": "CREATE_COLLECTION", "project": CRM,
                                                 "collection": LEADS}), "OK")
        for name, source in (("lib", LIB_SOURCE), ("normalizer", NORMALIZER_SOURCE), ("notifier", NOTIFIER_SOURCE),
                             ("rollup", ROLLUP_SOURCE)):
            check_status(f"save procedure {name}", c.send({"type": "SAVE_PROCEDURE", "project": SHOP,
                                                          "name": name, "source": source}), "OK")
        check_status("install the before trigger", c.send({
            "type": "SAVE_TRIGGER", "project": SHOP, "collection": ORDERS, "name": "normalize",
            "events": ["CREATED", "UPDATED"], "procedureName": "normalizer", "timing": "BEFORE"}), "OK")
        for start in range(0, ORDER_COUNT, 500):
            check_status(f"save orders {start}..", c.send({
                "type": "BULK_SAVE", "project": SHOP, "collection": ORDERS,
                "documents": [order(i) for i in range(start, start + 500)]}), "OK")
        check_status("save items", c.send({"type": "BULK_SAVE", "project": SHOP, "collection": ITEMS,
                                           "documents": [{"_id": f"i{i}", "name": f"item {i}"} for i in range(5)]}),
                     "OK")
        check_status("create crm.notes", c.send({"type": "CREATE_COLLECTION", "project": CRM,
                                                 "collection": NOTES}), "OK")
        for start in range(0, NOTE_COUNT, 400):
            check_status(f"save notes {start}..", c.send({
                "type": "BULK_SAVE", "project": CRM, "collection": NOTES,
                "documents": [{"_id": f"n{i:05d}", "body": f"{i}:" + "n" * 2000} for i in range(start, start + 400)]}),
                "OK")
        check_status("save leads", c.send({"type": "BULK_SAVE", "project": CRM, "collection": LEADS,
                                           "documents": [{"_id": f"l{i}", "score": i} for i in range(7)]}), "OK")
        check_status("index orders.customer", c.send({"type": "CREATE_INDEX", "project": SHOP,
                                                      "collection": ORDERS, "field": "customer"}), "OK")
        check_status("schema on orders", c.send({"type": "SAVE_SCHEMA", "project": SHOP,
                                                 "collection": ORDERS,
                                                 "schema": {"type": "object", "required": ["qty"]}}), "OK")
        check_status("install the after trigger, with its own run timeout", c.send({
            "type": "SAVE_TRIGGER", "project": SHOP, "collection": ORDERS, "name": "notify",
            "events": ["CREATED"], "procedureName": "notifier", "timeoutMs": NOTIFY_TIMEOUT_MS}), "OK")
        check_status("install a schedule with args", c.send({
            "type": "SAVE_SCHEDULE", "project": SHOP, "name": "nightly", "procedureName": "rollup",
            "cron": "0 3 * * *", "args": {"limit": 7}}), "OK")
        check_status("expose the rollup over HTTP", c.send({
            "type": "SAVE_ENTRYPOINT", "project": SHOP, "name": "rollupHttp", "method": "POST",
            "path": "/rollup/{day}", "procedureName": "rollup", "timeoutMs": 5000, "description": "manual"}), "OK")
        check_status("one RUN_SCRIPT", c.send({"type": "RUN_SCRIPT", "project": SHOP, "script": "return 1;"}),
                     "OK")
        check("script_runs exists on the source", bu.wait_until(lambda: "script_runs" in (c.send({
            "type": "LIST_COLLECTIONS", "project": SHOP}).get("collections") or []), 15.0))


def page_files(work_dir: str, project: str, coll: str) -> int:
    folder = os.path.join(work_dir, "db", project, coll)
    return sum(1 for name in os.listdir(folder) if name.endswith(".dat")) if os.path.isdir(folder) else 0


def test_exec(cwd: str):
    section("--exec")
    single = client(cwd, "--exec", '{"type":"LIST_PROJECTS"}')
    lines = single.stdout.decode().splitlines()
    check("one command exits 0", single.returncode == 0, single.stderr.decode())
    check("and prints one OK line", len(lines) == 1 and json.loads(lines[0]).get("status") == "OK", str(lines))
    double = client(cwd, "--exec", '{"type":"LIST_PROJECTS"}', "--exec", '{"type":"LIST_PROJECTS"}')
    check("two --exec flags print two lines", len(double.stdout.decode().splitlines()) == 2)
    piped = client(cwd, "--exec", stdin=b'{"type":"LIST_PROJECTS"}\n{"type":"LIST_PROJECTS"}\n')
    check("commands piped on stdin work", piped.returncode == 0 and len(piped.stdout.decode().splitlines()) == 2,
          piped.stderr.decode())
    missing = client(cwd, "--exec", json.dumps({"type": "FIND_BY_ID", "project": SHOP, "collection": ORDERS,
                                                "_id": "nope"}))
    check("a failing command exits 1", missing.returncode == 1, missing.stdout.decode())
    check("a wrong password exits 3", client(cwd, "--exec", "{}", password="wrong").returncode == 3)
    check("no mode exits 2", client(cwd, "--host", HOST).returncode == 2)
    check("a closed port exits 3", client(cwd, "--exec", "{}", port=1).returncode == 3)


def test_health(cwd: str, log_path: str):
    section("--health")
    ready = client(cwd, "--health", password=None)
    out = ready.stdout.decode()
    check("--health exits 0 against a ready server, without a password", ready.returncode == 0,
          ready.stderr.decode())
    check("and prints the SERVER_INFO reply", json.loads(out).get("server") == {"state": "READY"}, out)
    check("--health against a closed port exits 3", client(cwd, "--health", port=1, password=None).returncode == 3)
    version = send(SOURCE_PORT, {"type": "SERVER_INFO"}).get("server", {}).get("version")
    with open(log_path, encoding="utf-8", errors="replace") as log:
        check("the server log names the version SERVER_INFO reports", f"MPP {version} starting" in log.read(),
              str(version))


def test_shell(cwd: str):
    section("--shell")
    script = (json.dumps({"type": "CREATE_PROJECT", "project": "client_shell_project"}) + "\n"
              + '{"type":"LIST_PROJECTS"}\nexit\n').encode()
    result = client(cwd, "--shell", stdin=script)
    out = result.stdout.decode()
    check("the shell exits 0", result.returncode == 0, result.stderr.decode())
    check("replies are pretty-printed", '\n  "status": "OK"' in out, out[:300])
    projects = send(SOURCE_PORT, {"type": "LIST_PROJECTS"}).get("projects") or []
    check("the project exists afterwards", "client_shell_project" in projects)
    send(SOURCE_PORT, {"type": "DROP_PROJECT", "project": "client_shell_project"})


def test_round_trip(cwd: str, source_state: dict) -> bytes:
    section("Dump and restore round trip")
    plain = client(cwd, "--dump")
    check("--dump exits 0", plain.returncode == 0, plain.stderr.decode())
    check("progress goes to stderr", f"{SHOP}.{ORDERS}: {ORDER_COUNT} documents" in plain.stderr.decode(),
          plain.stderr.decode())
    check("a collection spanning several page files dumps whole",
          f"{CRM}.{NOTES}: {NOTE_COUNT} documents" in plain.stderr.decode(), plain.stderr.decode())
    compressed = client(cwd, "--dump", "--compress")
    check("--dump --compress exits 0", compressed.returncode == 0, compressed.stderr.decode())
    check("the compressed dump starts with the gzip magic", compressed.stdout[:2] == b"\x1f\x8b")
    check("and gunzips to the plain dump", gzip.decompress(compressed.stdout) == plain.stdout)
    lines = plain.stdout.decode().splitlines()
    check("every line is a request with a type", all("type" in json.loads(line) for line in lines))
    check("script_runs is not dumped", all(json.loads(line).get("collection") != "script_runs" for line in lines))

    restored = client(cwd, "--restore", port=TARGET_PORT, stdin=compressed.stdout)
    check("--restore exits 0", restored.returncode == 0, restored.stderr.decode())
    check("restore reports its count", f"restored {len(lines)} requests" in restored.stderr.decode(),
          restored.stderr.decode()[-300:])
    target_state = snapshot(TARGET_PORT)
    for project in (SHOP, CRM):
        check(f"{project} matches the source",
              user_view(target_state).get(project) == user_view(source_state).get(project))
    check("no script_runs on the target", "script_runs" not in target_state[SHOP]["collections"])
    check("the after trigger did not fire during the restore",
          bu.holds_throughout(lambda: not documents_of_port(TARGET_PORT, SHOP, FIRED), 3.0))

    again = client(cwd, "--restore", port=TARGET_PORT, stdin=compressed.stdout)
    check("restoring the same dump again exits 0", again.returncode == 0, again.stderr.decode())
    skip = {(SHOP, FIRED)}
    check("and leaves the same data (the after trigger's side effects aside)",
          user_view(snapshot(TARGET_PORT, skip)) == user_view(snapshot(SOURCE_PORT, skip)))
    return plain.stdout


def documents_of_port(port: int, project: str, coll: str) -> list:
    with admin(port) as conn:
        documents = documents_of(conn, project, coll)
    return documents


def test_restore_one_project(cwd: str):
    section("Restore one project")
    dumped = client(cwd, "--dump", "--projects", CRM)
    requests = [json.loads(line) for line in dumped.stdout.decode().splitlines()]
    check("the subset dump holds only that project", {r["project"] for r in requests} == {CRM})
    shop_before = user_view(snapshot(TARGET_PORT, {(SHOP, FIRED)}))[SHOP]
    check_status("drop it on the target", send(TARGET_PORT, {"type": "DROP_PROJECT", "project": CRM}), "OK")
    restored = client(cwd, "--restore", port=TARGET_PORT, stdin=dumped.stdout)
    check("restoring the subset exits 0", restored.returncode == 0, restored.stderr.decode())
    check("the project matches the source", snapshot(TARGET_PORT)[CRM] == snapshot(SOURCE_PORT)[CRM])
    check("the other project is untouched", user_view(snapshot(TARGET_PORT, {(SHOP, FIRED)}))[SHOP] == shop_before)


def test_restore_one_collection_into_a_live_server(cwd: str):
    section("Restore one collection into a live server")
    with admin(TARGET_PORT) as c:
        for i in range(3):
            c.send({"type": "SAVE", "project": SHOP, "collection": ORDERS,
                    "document": {**order(i), "qty": 1000 + i}})
        for i in (10, 11):
            check_status(f"delete o{i} on the target", c.send({"type": "DELETE", "project": SHOP,
                                                               "collection": ORDERS, "_id": f"o{i}"}), "OK")
        check_status("add a document the source lacks", c.send({
            "type": "SAVE", "project": SHOP, "collection": ORDERS, "document": {**order(99999)}}), "OK")
    items_before = documents_of_port(TARGET_PORT, SHOP, ITEMS)
    schedules_before = snapshot(TARGET_PORT, {(SHOP, FIRED)})[SHOP]["schedules"]

    dumped = client(cwd, "--dump", "--collections", f"{SHOP}.{ORDERS}")
    requests = [json.loads(line) for line in dumped.stdout.decode().splitlines()]
    types = [r["type"] for r in requests]
    check("one CREATE_PROJECT and one CREATE_COLLECTION",
          types.count("CREATE_PROJECT") == 1 and types.count("CREATE_COLLECTION") == 1, str(types[:5]))
    check("its triggers and the procedures they need, imports included",
          sorted(r["name"] for r in requests if r["type"] == "SAVE_PROCEDURE") == ["lib", "normalizer", "notifier"]
          and sorted(r["name"] for r in requests if r["type"] == "SAVE_TRIGGER") == ["normalize", "notify"])
    check("the after trigger keeps its timeoutMs in the dump",
          [r.get("timeoutMs") for r in requests if r["type"] == "SAVE_TRIGGER" and r["name"] == "notify"]
          == [NOTIFY_TIMEOUT_MS], str([r for r in requests if r["type"] == "SAVE_TRIGGER"]))
    check("no other collection and no schedule",
          {r.get("collection") for r in requests if "collection" in r} == {ORDERS}
          and "SAVE_SCHEDULE" not in types)

    restored = client(cwd, "--restore", port=TARGET_PORT, stdin=dumped.stdout)
    check("the merge exits 0 although the project exists", restored.returncode == 0, restored.stderr.decode())
    target = {json.loads(d)["_id"]: json.loads(d) for d in documents_of_port(TARGET_PORT, SHOP, ORDERS)}
    source = {json.loads(d)["_id"]: json.loads(d) for d in documents_of_port(SOURCE_PORT, SHOP, ORDERS)}
    check("the changed documents match the source again", all(target.get(f"o{i}") == source[f"o{i}"] for i in range(3)))
    check("the deleted ones are back", all(target.get(f"o{i}") == source[f"o{i}"] for i in (10, 11)))
    check("the extra document is still there", "o99999" in target)
    check("collection B is unchanged", documents_of_port(TARGET_PORT, SHOP, ITEMS) == items_before)
    check("the schedules are unchanged", snapshot(TARGET_PORT, {(SHOP, FIRED)})[SHOP]["schedules"] == schedules_before)

    ghost = client(cwd, "--dump", "--collections", f"{SHOP}.ghost")
    check("a collection the source lacks exits 1", ghost.returncode == 1, ghost.stderr.decode())
    check("before anything reaches stdout", ghost.stdout == b"")


USER_PASSWORD = "client_user_pass1"


def create_user(port: int, name: str, project_perms=None, script_perms=None):
    check_status(f"create {name} on {port}", send(port, {
        "type": "CREATE_USER", "username": name, "password": USER_PASSWORD, "admin": False, "globalPermissions": [],
        "projectPermissions": project_perms or {}, "collectionPermissions": {},
        "scriptPermissions": script_perms or {}}),
                 "OK")


def as_user(cwd: str, user: str, *args, port: int = SOURCE_PORT, stdin: bytes = b""):
    return client(cwd, *args, "--user", user, port=port, stdin=stdin, password=USER_PASSWORD)


def project_names(dump: bytes) -> set:
    return {json.loads(line).get("project") for line in dump.decode().splitlines()}


def dumped_types(dump: bytes) -> list:
    return [json.loads(line)["type"] for line in dump.decode().splitlines()]


def document_of(port: int, project: str, coll: str, doc_id: str) -> dict | None:
    return send(port, {"type": "FIND_BY_ID", "project": project, "collection": coll,
                       "_id": doc_id}).get("document")


def test_non_admin_dump_and_restore(cwd: str):
    section("Non-admin dump and restore")
    for port in (SOURCE_PORT, TARGET_PORT):
        create_user(port, "client_owner", script_perms={CRM: "RUN"})
        check_status(f"client_owner owns {SHOP} on {port}", send(port, {
            "type": "SET_PROJECT_OWNERS", "project": SHOP, "owners": ["client_owner"]}), "OK")
        create_user(port, "client_reader", project_perms={CRM: "READ"})
        create_user(port, "client_writer", project_perms={SHOP: "READ_WRITE"}, script_perms={SHOP: "MANAGE"})
    create_user(SOURCE_PORT, "client_nobody")

    owner_dump = as_user(cwd, "client_owner", "--dump", "--projects", SHOP)
    check("an owner dumps their project", owner_dump.returncode == 0, owner_dump.stderr.decode())
    admin_dump = client(cwd, "--dump", "--projects", SHOP)
    check("and gets the same dump an admin gets", owner_dump.stdout == admin_dump.stdout)
    check_status("change an order on the target", send(TARGET_PORT, {
        "type": "SAVE", "project": SHOP, "collection": ORDERS, "document": {**order(5), "qty": 777}}), "OK")
    owner_restore = as_user(cwd, "client_owner", "--restore", port=TARGET_PORT, stdin=owner_dump.stdout)
    check("the owner restores into their existing project", owner_restore.returncode == 0,
          owner_restore.stderr.decode()[-400:])
    check("without sending its CREATE_PROJECT", "skipped 1 existing projects" in owner_restore.stderr.decode(),
          owner_restore.stderr.decode()[-200:])
    check("the changed order matches the source again",
          document_of(TARGET_PORT, SHOP, ORDERS, "o5") == document_of(SOURCE_PORT, SHOP, ORDERS, "o5"))
    whole = as_user(cwd, "client_owner", "--dump")
    check("the owner's whole-server dump exits 0", whole.returncode == 0, whole.stderr.decode())
    check("and holds only the readable project", project_names(whole.stdout) == {SHOP},
          str(project_names(whole.stdout)))
    check("and notes the visible but unreadable one", f"note: {CRM} was not dumped" in whole.stderr.decode(),
          whole.stderr.decode())

    collection_ref = f"{SHOP}.{ORDERS}"
    owner_orders = as_user(cwd, "client_owner", "--dump", "--collections", collection_ref)
    check("an owner dumps one collection", owner_orders.returncode == 0, owner_orders.stderr.decode())
    admin_orders = client(cwd, "--dump", "--collections", collection_ref)
    check("and gets the same collection dump an admin gets", owner_orders.stdout == admin_orders.stdout)
    owner_orders_types = dumped_types(owner_orders.stdout)
    check("with the collection's triggers and the procedures they need",
          owner_orders_types.count("SAVE_PROCEDURE") == 3 and owner_orders_types.count("SAVE_TRIGGER") == 2,
          str(owner_orders_types))
    readmin = client(cwd, "--restore", port=TARGET_PORT, stdin=admin_orders.stdout)
    check("an admin re-saves the collection's definitions on the target", readmin.returncode == 0,
          readmin.stderr.decode()[-300:])
    check_status("change an order on the target", send(TARGET_PORT, {
        "type": "SAVE", "project": SHOP, "collection": ORDERS, "document": {**order(6), "qty": 888}}), "OK")
    check_status("delete an order on the target", send(TARGET_PORT, {
        "type": "DELETE", "project": SHOP, "collection": ORDERS, "_id": "o7"}), "OK")
    owner_orders_restore = as_user(cwd, "client_owner", "--restore", port=TARGET_PORT, stdin=owner_orders.stdout)
    check("the owner restores the collection over definitions the admin defined",
          owner_orders_restore.returncode == 0, owner_orders_restore.stderr.decode()[-400:])
    check("without sending its CREATE_PROJECT",
          "skipped 1 existing projects" in owner_orders_restore.stderr.decode(),
          owner_orders_restore.stderr.decode()[-200:])
    check("the changed and deleted orders match the source again",
          all(document_of(TARGET_PORT, SHOP, ORDERS, doc_id) == document_of(SOURCE_PORT, SHOP, ORDERS, doc_id)
              for doc_id in ("o6", "o7")))
    target_triggers = send(TARGET_PORT, {"type": "LIST_TRIGGERS", "project": SHOP}).get("triggers") or []
    check("and the collection's triggers are now defined by the owner",
          sorted(t["definer"] for t in target_triggers if t.get("collection") == ORDERS)
          == ["client_owner", "client_owner"], str([(t["name"], t.get("definer")) for t in target_triggers]))

    reader_dump = as_user(cwd, "client_reader", "--dump", "--projects", CRM)
    reader_types = dumped_types(reader_dump.stdout)
    check("a READ user dumps data", reader_dump.returncode == 0 and "BULK_SAVE" in reader_types,
          reader_dump.stderr.decode())
    definitions = {"SAVE_PROCEDURE", "SAVE_TRIGGER", "SAVE_SCHEDULE", "SAVE_ENTRYPOINT"}
    check("without definitions", not definitions & set(reader_types), str(reader_types))
    check("and notes what it skipped", f"note: procedures of {CRM} were not dumped" in reader_dump.stderr.decode(),
          reader_dump.stderr.decode())
    reader_restore = as_user(cwd, "client_reader", "--restore", port=TARGET_PORT, stdin=reader_dump.stdout)
    check("a READ user cannot restore", reader_restore.returncode == 1, reader_restore.stderr.decode())
    check("and is stopped right after the skipped CREATE_PROJECT", "line 2: " in reader_restore.stderr.decode()
          and "FORBIDDEN" in reader_restore.stderr.decode(), reader_restore.stderr.decode()[-300:])

    check_status("add an item the source lacks", send(TARGET_PORT, {
        "type": "SAVE", "project": SHOP, "collection": ITEMS, "document": {"_id": "i_extra", "name": "x"}}),
                 "OK")
    items_dump = as_user(cwd, "client_writer", "--dump", "--collections", f"{SHOP}.{ITEMS}")
    check("a READ_WRITE + MANAGE user dumps a collection", items_dump.returncode == 0, items_dump.stderr.decode())
    items_restore = as_user(cwd, "client_writer", "--restore", port=TARGET_PORT, stdin=items_dump.stdout)
    check("and merges it into the target", items_restore.returncode == 0, items_restore.stderr.decode()[-300:])
    target_items = documents_of_port(TARGET_PORT, SHOP, ITEMS)
    check("keeping the target's extra item",
          any(json.loads(doc)["_id"] == "i_extra" for doc in target_items)
          and set(documents_of_port(SOURCE_PORT, SHOP, ITEMS)) <= set(target_items))
    orders_dump = as_user(cwd, "client_writer", "--dump", "--collections", f"{SHOP}.{ORDERS}")
    orders_restore = as_user(cwd, "client_writer", "--restore", port=TARGET_PORT, stdin=orders_dump.stdout)
    check("definitions bound by another user stop the writer's restore",
          orders_restore.returncode == 1 and "403-4" in orders_restore.stderr.decode(),
          orders_restore.stderr.decode()[-300:])

    nobody = as_user(cwd, "client_nobody", "--dump")
    check("a user with no grant dumps nothing", nobody.returncode == 0 and nobody.stdout == b"",
          nobody.stderr.decode())


MULTI = "client_multi"
PRODUCTS = "products"
BIG = "big_rows"
BIG_ROWS = 400
BIG_ROW_BYTES = 100_000
SMALL_CLIENT_HEAP = "-Xmx32m"
WIDE = "client_wide"
WIDE_ROWS = 160
WIDE_ROW_BYTES = 60_000
WIDE_LINE_BYTES = 1_000_000
HALVED = "client_halved"
HALVED_ROWS = 40
HALVED_ROW_BYTES = 200_000
HALVED_REPLY_CAP = 2_000_000


def registered_indexes(port: int, project: str, coll: str, kind: str = "indexes") -> list:
    stats = send(port, {"type": "GET_PROJECT_STATS"}).get("stats", {}).get("projects", [])
    return sorted(index for d in stats if d.get("name") == project for c in d.get("collections", [])
                  if c.get("name") == coll for index in c.get(kind) or [])


def test_dump_restore_keeps_unique_indexes(cwd: str):
    section("Dump and restore of a unique compound index and a text index")
    with admin(SOURCE_PORT) as c:
        c.send({"type": "CREATE_PROJECT", "project": MULTI})
        c.send({"type": "CREATE_COLLECTION", "project": MULTI, "collection": PRODUCTS})
        c.send({"type": "SAVE", "project": MULTI, "collection": PRODUCTS,
                "document": {"_id": "p1", "sku": "s1", "color": "red"}})
        check_status("a plain index", c.send({"type": "CREATE_INDEX", "project": MULTI,
                                              "collection": PRODUCTS, "field": "color"}), "OK")
        check_status("a unique compound index", c.send({"type": "CREATE_INDEX", "project": MULTI,
                                                        "collection": PRODUCTS, "field": "sku,color",
                                                        "unique": True}), "OK")
        check_status("a text index beside the plain one", c.send({
            "type": "CREATE_INDEX", "project": MULTI, "collection": PRODUCTS, "field": "color",
            "text": True}), "OK")
    dumped = client(cwd, "--dump", "--projects", MULTI)
    restored = client(cwd, "--restore", port=TARGET_PORT, stdin=dumped.stdout)
    check("--restore exits 0", restored.returncode == 0, restored.stderr.decode())
    check("the target registers both indexes", registered_indexes(TARGET_PORT, MULTI, PRODUCTS) == ["color", "sku,color"],
          str(registered_indexes(TARGET_PORT, MULTI, PRODUCTS)))
    check("only the compound one is unique",
          registered_indexes(TARGET_PORT, MULTI, PRODUCTS, "uniqueIndexes") == ["sku,color"])
    check("the text index came along on its own", registered_indexes(TARGET_PORT, MULTI, PRODUCTS, "textIndexes")
          == ["color"], str(registered_indexes(TARGET_PORT, MULTI, PRODUCTS, "textIndexes")))
    found = send(TARGET_PORT, {"type": "AGGREGATE", "project": MULTI, "collection": PRODUCTS, "analyze": True,
                               "pipeline": [{"type": "FILTER", "operator": {
                                   "fieldOperatorType": "TEXT", "field": "color", "value": "RED"}}]})
    check("and answers TEXT on the target", [r.get("_id") for r in found.get("results") or []] == ["p1"]
          and "color~text" in (found.get("analyzeResult") or {}).get("indexesUsed", []), str(found))
    refused = send(TARGET_PORT, {"type": "SAVE", "project": MULTI, "collection": PRODUCTS,
                                 "document": {"_id": "p2", "sku": "S1", "color": "RED"}})
    check("and the target enforces it", refused.get("errorCode") == "409-26", str(refused))
    for port in (SOURCE_PORT, TARGET_PORT):
        send(port, {"type": "DROP_PROJECT", "project": MULTI})


def test_dump_restore_multi_field_index_round_trip(cwd: str):
    section("Dump and restore of several indexes as one CREATE_INDEX")
    with admin(SOURCE_PORT) as c:
        check_status(f"create {MULTI}", c.send({"type": "CREATE_PROJECT", "project": MULTI}), "OK")
        check_status(f"create {MULTI}.{PRODUCTS}", c.send({"type": "CREATE_COLLECTION", "project": MULTI,
                                                           "collection": PRODUCTS}), "OK")
        check_status("save products", c.send({"type": "BULK_SAVE", "project": MULTI, "collection": PRODUCTS,
                                              "documents": [{"_id": f"p{i}", "sku": f"s{i}", "color": f"c{i % 4}",
                                                           "price": i, "tags": [f"t{i % 3}"]} for i in range(300)]}),
                     "OK")
        check_status("index four fields with one request", c.send({
            "type": "CREATE_INDEX", "project": MULTI, "collection": PRODUCTS,
            "fields": ["sku", "color", "price", "tags"]}), "OK")
    dumped = client(cwd, "--dump", "--projects", MULTI)
    check("--dump of the project exits 0", dumped.returncode == 0, dumped.stderr.decode())
    create_index_lines = [json.loads(line) for line in dumped.stdout.decode().splitlines()
                          if json.loads(line).get("type") == "CREATE_INDEX"]
    check("the dump holds one CREATE_INDEX for the collection", len(create_index_lines) == 1, str(create_index_lines))
    check("naming every indexed field", bool(create_index_lines) and sorted(create_index_lines[0].get("fields") or [])
          == ["color", "price", "sku", "tags"], str(create_index_lines))
    restored = client(cwd, "--restore", port=TARGET_PORT, stdin=dumped.stdout)
    check("--restore exits 0", restored.returncode == 0, restored.stderr.decode())
    check("the target registers the same indexes",
          registered_indexes(TARGET_PORT, MULTI, PRODUCTS) == registered_indexes(SOURCE_PORT, MULTI, PRODUCTS)
          == ["color", "price", "sku", "tags"], str(registered_indexes(TARGET_PORT, MULTI, PRODUCTS)))
    for field, value in (("color", "c2"), ("tags", ["t1"])):
        query = {"type": "AGGREGATE", "project": MULTI, "collection": PRODUCTS,
                 "pipeline": [bu.filter_step(field, "EQUALS", value)], "analyze": True}
        target = send(TARGET_PORT, query)
        check(f"the restored {field} index answers like the source",
              bu.ids_of(target) == bu.ids_of(send(SOURCE_PORT, query)) and bool(bu.ids_of(target))
              and field in (target.get("analyzeResult") or {}).get("indexesUsed", []),
              str(target.get("analyzeResult")))
    again = client(cwd, "--restore", port=TARGET_PORT, stdin=dumped.stdout)
    check("restoring it again is idempotent", again.returncode == 0, again.stderr.decode())
    for port in (SOURCE_PORT, TARGET_PORT):
        send(port, {"type": "DROP_PROJECT", "project": MULTI})


def test_exec_large_result_small_client_heap(cwd: str):
    section("--exec relays a large result through a small client heap")
    with admin(SOURCE_PORT) as c:
        check_status(f"create {CRM}.{BIG}", c.send({"type": "CREATE_COLLECTION", "project": CRM,
                                                    "collection": BIG}), "OK")
        for start in range(0, BIG_ROWS, 40):
            check_status(f"save big rows {start}..", c.send({
                "type": "BULK_SAVE", "project": CRM, "collection": BIG,
                "documents": [{"_id": f"b{i:04d}", "body": f"{i}:" + "b" * BIG_ROW_BYTES}
                            for i in range(start, start + 40)]}), "OK")
    request = json.dumps({"type": "AGGREGATE", "project": CRM, "collection": BIG, "pipeline": []})
    command = ["java", SMALL_CLIENT_HEAP, "-jar", bu.JAR_PATH, "--exec", request, "--port", str(SOURCE_PORT),
               "--password", bu.PASSWORD]
    result = subprocess.run(command, check=False, capture_output=True, cwd=cwd, timeout=CLIENT_TIMEOUT_S)
    check(f"--exec with {SMALL_CLIENT_HEAP} exits 0", result.returncode == 0, result.stderr.decode()[-500:])
    lines = result.stdout.decode().splitlines()
    check("it prints one line", len(lines) == 1, f"{len(lines)} lines")
    reply = json.loads(lines[0]) if len(lines) == 1 else {}
    check(f"holding all {BIG_ROWS} rows (about {BIG_ROWS * BIG_ROW_BYTES // 1_000_000} MB)",
          reply.get("status") == "OK" and len(reply.get("results") or []) == BIG_ROWS,
          f"{len(result.stdout)} bytes")
    send(SOURCE_PORT, {"type": "DROP_COLLECTION", "project": CRM, "collection": BIG})


def test_dump_restore_of_multi_megabyte_lines(cwd: str):
    section("Dump and restore of multi-megabyte BULK_SAVE lines")
    with admin(SOURCE_PORT) as c:
        check_status(f"create {WIDE}", c.send({"type": "CREATE_PROJECT", "project": WIDE}), "OK")
        check_status(f"create {WIDE}.{BIG}", c.send({"type": "CREATE_COLLECTION", "project": WIDE,
                                                     "collection": BIG}), "OK")
        for start in range(0, WIDE_ROWS, 20):
            check_status(f"save wide rows {start}..", c.send({
                "type": "BULK_SAVE", "project": WIDE, "collection": BIG,
                "documents": [{"_id": f"w{i:04d}", "body": f"{i}:" + "w" * WIDE_ROW_BYTES, "n": i}
                            for i in range(start, start + 20)]}), "OK")
    dumped = client(cwd, "--dump", "--projects", WIDE)
    check("--dump of the wide project exits 0", dumped.returncode == 0, dumped.stderr.decode())
    longest = max(len(line) for line in dumped.stdout.splitlines())
    check("its BULK_SAVE lines are several megabytes, past many write chunks", longest > WIDE_LINE_BYTES,
          f"longest line {longest} bytes")
    restored = client(cwd, "--restore", port=TARGET_PORT, stdin=dumped.stdout)
    check("--restore of the wide lines exits 0", restored.returncode == 0, restored.stderr.decode())
    check("every wide document is restored byte for byte",
          documents_of_port(TARGET_PORT, WIDE, BIG) == documents_of_port(SOURCE_PORT, WIDE, BIG)
          and len(documents_of_port(TARGET_PORT, WIDE, BIG)) == WIDE_ROWS)
    update = {"type": "SAVE", "project": WIDE, "collection": BIG,
              "document": {"_id": "w0007", "body": "rewritten", "n": 7}}
    check_status("the restored collection takes a write", send(TARGET_PORT, update), "OK")
    check("and reads it back", (document_of(TARGET_PORT, WIDE, BIG, "w0007") or {}).get("body") == "rewritten")
    for port in (SOURCE_PORT, TARGET_PORT):
        send(port, {"type": "DROP_PROJECT", "project": WIDE})


def test_dump_halves_a_page_past_the_reply_cap(cwd: str):
    section(f"--dump halves a page whose reply passes the client's cap ({HALVED_REPLY_CAP} bytes)")
    with admin(SOURCE_PORT) as c:
        check_status(f"create {HALVED}", c.send({"type": "CREATE_PROJECT", "project": HALVED}), "OK")
        check_status(f"create {HALVED}.{BIG}", c.send({"type": "CREATE_COLLECTION", "project": HALVED,
                                                       "collection": BIG}), "OK")
        for start in range(0, HALVED_ROWS, 5):
            check_status(f"save halved rows {start}..", c.send({
                "type": "BULK_SAVE", "project": HALVED, "collection": BIG,
                "documents": [{"_id": f"h{i:03d}", "body": "h" * HALVED_ROW_BYTES, "n": i}
                            for i in range(start, start + 5)]}), "OK")
    dumped = client(cwd, "--dump", "--projects", HALVED, "--max-reply-bytes", str(HALVED_REPLY_CAP))
    check("--dump with a small reply cap exits 0", dumped.returncode == 0, dumped.stderr.decode())
    check("it reports every document", f"{HALVED}.{BIG}: {HALVED_ROWS} documents" in dumped.stderr.decode(),
          dumped.stderr.decode())
    restored = client(cwd, "--restore", port=TARGET_PORT, stdin=dumped.stdout)
    check("--restore of the halved dump exits 0", restored.returncode == 0, restored.stderr.decode())
    check("every document is restored byte for byte",
          documents_of_port(TARGET_PORT, HALVED, BIG) == documents_of_port(SOURCE_PORT, HALVED, BIG)
          and len(documents_of_port(TARGET_PORT, HALVED, BIG)) == HALVED_ROWS)
    too_small = client(cwd, "--dump", "--projects", HALVED, "--max-reply-bytes", str(HALVED_ROW_BYTES // 2))
    check("a document larger than the cap fails the dump and names where it was",
          too_small.returncode != 0 and "after the start" in too_small.stderr.decode(), too_small.stderr.decode())
    for port in (SOURCE_PORT, TARGET_PORT):
        send(port, {"type": "DROP_PROJECT", "project": HALVED})


def test_hygiene(cwd: str, plain_dump: bytes):
    section("Hygiene")
    check("the client working directory stays empty", os.listdir(cwd) == [], str(os.listdir(cwd)))
    check("every dump line parses as a request",
          all(isinstance(json.loads(line).get("type"), str) for line in plain_dump.decode().splitlines()))


def test_dump_with_schedules_turned_off(cwd: str, work_dir: str, log_path: str):
    section("A server with schedulesEnabled=false is dumped without its schedules")
    write_config(work_dir, SOURCE_PORT, schedulesEnabled=False)
    proc = bu.start_server(work_dir, log_path, port=SOURCE_PORT)
    try:
        dump = client(cwd, "--dump", "--projects", CRM)
        check("--dump exits 0", dump.returncode == 0, f"exit {dump.returncode} {dump.stderr.decode()[-300:]}")
        check("a note names what was left out", f"note: schedules of {CRM} were not dumped" in dump.stderr.decode(),
              dump.stderr.decode()[-300:])
        check("the documents are in it", b'"BULK_SAVE"' in dump.stdout, dump.stdout.decode()[:200])
    finally:
        bu.stop_server(proc, port=SOURCE_PORT)


def test_tls(cwd: str, work_dir: str, log_path: str):
    section("TLS")
    write_config(work_dir, SOURCE_PORT, tlsEnabled=True, tlsKeystorePath="certs/mpp.p12",
                 tlsKeystorePassword="changeit", entrypointPort=1, unknown_keys=("entrypointPort",))
    proc = bu.start_server(work_dir, log_path, port=SOURCE_PORT)
    try:
        trusted = bu.wait_until(lambda: client(cwd, "--tls", "--insecure", "--exec", '{"type":"LIST_PROJECTS"}')
                                .returncode == 0, 30.0)
        check("--tls --insecure exits 0", bool(trusted))
        health = client(cwd, "--health", "--tls", "--insecure", password=None)
        check("--health --tls --insecure exits 0", health.returncode == 0, health.stderr.decode())
        for mode in (("--health",), ("--exec", '{"type":"LIST_PROJECTS"}')):
            plaintext = client(cwd, *mode)
            check(f"{mode[0]} without --tls exits 3 and says to add it",
                  plaintext.returncode == 3 and "add --tls" in plaintext.stderr.decode() and not plaintext.stdout,
                  f"exit {plaintext.returncode} {plaintext.stderr.decode()}")
        check("a key the server doesn't know is named at startup",
              "keys the server doesn't know, and ignores them: entrypointPort." in bu.read_log(log_path),
              "no log line")
        insecure = client(cwd, "--tls", "--insecure", "--exec", '{"type":"LIST_PROJECTS"}')
        check("--insecure warns on stderr", insecure.stderr.decode().startswith("WARNING: --insecure is active"),
              insecure.stderr.decode())
        check("and keeps stdout to the reply alone", json.loads(insecure.stdout.decode()).get("status") == "OK",
              insecure.stdout.decode()[:200])
        verified = client(cwd, "--tls", "--exec", '{"type":"LIST_PROJECTS"}')
        check("--tls against the self-signed certificate exits 3", verified.returncode == 3, verified.stderr.decode())
        check("a verified --tls prints no insecure warning", "--insecure" not in verified.stderr.decode(),
              verified.stderr.decode())
    finally:
        bu.stop_server(proc, port=SOURCE_PORT)


def main():
    bu.banner("Client (shell, exec, dump/restore) test suite", HOST, SOURCE_PORT)
    bu.require_jar()
    for port in (SOURCE_PORT, TARGET_PORT):
        if bu.port_open(HOST, port):
            print(f"port {port} is already in use", file=sys.stderr)
            sys.exit(1)

    source_dir = tempfile.mkdtemp(prefix="mpp-client-source-")
    target_dir = tempfile.mkdtemp(prefix="mpp-client-target-")
    client_dir = tempfile.mkdtemp(prefix="mpp-client-cwd-")
    source_log = os.path.join(source_dir, "server.out")
    target_log = os.path.join(target_dir, "server.out")
    source = target = None
    try:
        write_config(source_dir, SOURCE_PORT)
        write_config(target_dir, TARGET_PORT)
        source = bu.start_server(source_dir, source_log, port=SOURCE_PORT)
        target = bu.start_server(target_dir, target_log, port=TARGET_PORT)
        seed_source()
        check(f"{CRM}.{NOTES} spans several page files", page_files(source_dir, CRM, NOTES) >= 2,
              detail=f"{page_files(source_dir, CRM, NOTES)} page files")
        source_state = snapshot(SOURCE_PORT)
        test_exec(client_dir)
        test_health(client_dir, source_log)
        test_shell(client_dir)
        plain_dump = test_round_trip(client_dir, source_state)
        test_restore_one_project(client_dir)
        test_restore_one_collection_into_a_live_server(client_dir)
        test_non_admin_dump_and_restore(client_dir)
        test_dump_restore_multi_field_index_round_trip(client_dir)
        test_dump_restore_keeps_unique_indexes(client_dir)
        test_exec_large_result_small_client_heap(client_dir)
        test_dump_restore_of_multi_megabyte_lines(client_dir)
        test_dump_halves_a_page_past_the_reply_cap(client_dir)
        snapshots.test_dump_is_a_point_in_time_cut_under_writes(client_dir, client, SOURCE_PORT, TARGET_PORT)
        upload_cases.test_upload_and_download(client_dir, client, SOURCE_PORT)
        push_cases.test_push_and_test(client_dir, SOURCE_PORT)
        dump_file_cases.test_files_ride_the_dump(client_dir, client, SOURCE_PORT, TARGET_PORT)
        resource_cases.test_resources_ride_dump_and_push(client_dir, client, SOURCE_PORT, TARGET_PORT)
        test_hygiene(client_dir, plain_dump)
        bu.stop_server(source, port=SOURCE_PORT)
        source = None
        write_config(source_dir, SOURCE_PORT, snapshotMaxBytes="64kb", maxSnapshots=1, snapshotIdleTimeoutMs=2000)
        source = bu.start_server(source_dir, source_log, port=SOURCE_PORT)
        snapshots.test_a_snapshot_past_its_budget_is_aborted_and_the_writes_stand(SOURCE_PORT)
        snapshots.test_snapshots_are_released_on_disconnect_and_when_idle(SOURCE_PORT)
        bu.stop_server(source, port=SOURCE_PORT)
        source = None
        test_dump_with_schedules_turned_off(client_dir, source_dir, source_log)
        test_tls(client_dir, source_dir, source_log)
        formats.run_all(write_config, SOURCE_PORT)
    except Exception as exc:  # noqa: BLE001 - the suite reports rather than propagates
        print(f"\nunexpected failure: {exc}", file=sys.stderr)
        bu.dump_log(source_log)
        bu.dump_log(target_log)
        bu.record_failure()
    finally:
        bu.stop_server(source, port=SOURCE_PORT)
        bu.stop_server(target, port=TARGET_PORT)

    def dump_both_logs():
        bu.dump_log(source_log)
        bu.dump_log(target_log)

    bu.summary(on_failure=dump_both_logs)


if __name__ == "__main__":
    main()
