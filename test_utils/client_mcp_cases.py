import json
import os
import queue
import shutil
import subprocess
import tempfile
import threading
import time
import typing
import urllib.error
import urllib.request

import base_utils as bu
from base_utils import Conn, check, check_status, section

PROJECT = "mcp_app"
USER_PASSWORD = "Mcp-User-pass-1"
READER = "mcp_reader"
RUNNER = "mcp_runner"
REPLY_TIMEOUT_S = 60
UNEXPOSED = {"AUTHENTICATE", "CLOSE_CONNECTION", "LISTEN", "STOP_LISTEN", "DEBUG_ATTACH", "DEBUG_CONFIGURE",
             "DEBUG_SET_BREAKPOINTS", "DEBUG_CONTROL", "DEBUG_STACK_TRACE", "DEBUG_SCOPES", "DEBUG_VARIABLES",
             "DEBUG_EVALUATE", "DEBUG_SOURCE", "DEBUG_DETACH"}
LOCAL_TOOLS = {"upload_folder", "download_folder", "upload_file", "download_file", "session_info", "http_request"}
OPERATIONS = os.path.join(bu.REPO_ROOT, "clients", "protocol", "operations.json")
LIST_TODOS = 'import db from "db";\nreturn db.aggregate(db.name, "todos", []);'
MCP_SECRET_VALUE = "sk_test_mcp_7f3a9c"
COUNTER_SOURCE = "let calls = 0;\nexport function next() { calls += 1; return calls; }\n"
USE_RESOURCES = ("import resources from 'resources';\nconst counter = resources.get('mcpCounter');\n"
                 "const first = await counter.next();\nconst second = await counter.next();\n"
                 "return [resources.get('mcpFlags').beta, resources.get('mcpKey') === '" + MCP_SECRET_VALUE + "',"
                 " first, second];")


class McpProcess:
    def __init__(self, cwd: str, port: int, user: str = "admin", password: str = bu.PASSWORD,
                 local_root: str | None = None):
        command = ["java", "-jar", bu.JAR_PATH, "--mcp", "--port", str(port), "--user", user]
        if local_root is not None:
            command += ["--local-root", local_root]
        env = dict(os.environ, MPP_PASSWORD=password)
        self.process = subprocess.Popen(command, cwd=cwd, env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=subprocess.PIPE)
        self.stdin = typing.cast(typing.IO[bytes], self.process.stdin)
        self.stdout = typing.cast(typing.IO[bytes], self.process.stdout)
        self.stderr = typing.cast(typing.IO[bytes], self.process.stderr)
        self.lines: queue.Queue = queue.Queue()
        self.stdout_lines: list = []
        self.next_id = 0
        threading.Thread(target=self._pump, daemon=True).start()

    def _pump(self):
        for raw in self.stdout:
            line = raw.decode("utf-8").rstrip("\n")
            self.stdout_lines.append(line)
            self.lines.put(line)
        self.lines.put(None)

    def send_line(self, line: str):
        self.stdin.write((line + "\n").encode("utf-8"))
        self.stdin.flush()

    def notify(self, method: str, params: dict | None = None):
        message: dict[str, typing.Any] = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            message["params"] = params
        self.send_line(json.dumps(message))

    def request(self, method: str, params: dict | None = None) -> dict:
        self.next_id += 1
        message: dict[str, typing.Any] = {"jsonrpc": "2.0", "id": self.next_id, "method": method}
        if params is not None:
            message["params"] = params
        self.send_line(json.dumps(message))
        deadline = time.monotonic() + REPLY_TIMEOUT_S
        while True:
            line = self.lines.get(timeout=max(0.1, deadline - time.monotonic()))
            if line is None:
                raise RuntimeError("the MCP server exited: " + self.stderr_text())
            reply = json.loads(line)
            if reply.get("id") == self.next_id:
                return reply

    def call(self, tool: str, arguments: dict | None = None) -> dict:
        return self.request("tools/call", {"name": tool, "arguments": arguments or {}})

    def close(self) -> int:
        self.stdin.close()
        return self.process.wait(timeout=REPLY_TIMEOUT_S)

    def stderr_text(self) -> str:
        return self.stderr.read().decode("utf-8", "replace") if self.process.poll() is not None else ""


def text(reply: dict) -> str:
    return reply["result"]["content"][0]["text"]


def is_error(reply: dict) -> bool:
    return reply["result"]["isError"]


def wire(reply: dict) -> dict:
    try:
        return json.loads(text(reply))
    except (KeyError, ValueError):
        return {}


def check_tool_ok(label: str, reply: dict) -> bool:
    return check(label, "result" in reply and not is_error(reply), detail=json.dumps(reply)[:300])


def check_tool_refused(label: str, reply: dict, code_prefix: str) -> bool:
    ok = "result" in reply and is_error(reply) and (wire(reply).get("errorCode") or "").startswith(code_prefix)
    return check(label, ok, detail=json.dumps(reply)[:300])


def http_get(http_port: int, path: str) -> tuple[int, bytes]:
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{http_port}{path}", timeout=10) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.read()


def check_http_request_tool(mcp: McpProcess, http_port: int):
    reply = mcp.call("http_request", {"path": f"/{PROJECT}/todos"})
    transcript = text(reply)
    head, _, body = transcript.partition("\n\n")
    listed = json.loads(body) if body.startswith("[") else []
    check("http_request reaches the reported HTTP port",
          not is_error(reply) and transcript.startswith(f"GET http://127.0.0.1:{http_port}/{PROJECT}/todos\nHTTP 200 OK"),
          detail=transcript[:300])
    check("http_request shows the entrypoint's JSON body", sorted(r["_id"] for r in listed) == ["t1", "t2"],
          detail=transcript[:300])
    missing = mcp.call("http_request", {"path": f"/{PROJECT}/nope", "method": "DELETE"})
    check("an HTTP error status is a result, not a tool failure",
          not is_error(missing) and "\nHTTP 404 Not Found\n" in text(missing), detail=text(missing)[:300])
    refused = mcp.call("http_request", {"path": "ftp://example.com/"})
    check("a path that isn't an origin path is refused", "error" in refused, detail=json.dumps(refused)[:300])


def expected_tool_names() -> set:
    with open(OPERATIONS, encoding="utf-8") as fp:
        operations = json.load(fp)["operations"]
    return {op["name"].lower() for op in operations if op["name"] not in UNEXPOSED} | LOCAL_TOOLS


def tool_names(mcp: McpProcess) -> set:
    return {tool["name"] for tool in mcp.request("tools/list")["result"]["tools"]}


def write_site(root: str) -> dict:
    files = {"index.html": b"<h1>mcp site</h1>", "css/app.css": b"body { margin: 0 }", "img/dot.bin": os.urandom(4096)}
    for relative, content in files.items():
        path = os.path.join(root, *relative.split("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as fp:
            fp.write(content)
    return files


def test_handshake_and_catalogue(cwd: str, port: int):
    section("MCP: handshake, catalogue and resources")
    mcp = McpProcess(cwd, port)
    try:
        init = mcp.request("initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                          "clientInfo": {"name": "suite", "version": "1"}})
        check("initialize echoes the protocol version", init["result"]["protocolVersion"] == "2025-06-18")
        check("serverInfo names mpp", init["result"]["serverInfo"]["name"] == "mpp")
        mcp.notify("notifications/initialized")
        check("ping answers an empty object", mcp.request("ping")["result"] == {})
        names = tool_names(mcp)
        expected = expected_tool_names()
        check("an admin sees one tool per exposed operation plus the local tools", names == expected,
              detail=f"missing={sorted(expected - names)} extra={sorted(names - expected)}")
        resources = mcp.request("resources/list")["result"]["resources"]
        check("the protocol reference is listed", any(r["uri"] == "mpp://protocol/save_entrypoint" for r in resources))
        read = mcp.request("resources/read", {"uri": "mpp://protocol/save_entrypoint"})
        check("a section reads as markdown",
              read["result"]["contents"][0]["text"].startswith("### `SAVE_ENTRYPOINT`"))
        missing = mcp.request("resources/read", {"uri": "mpp://protocol/nope"})
        check("an unknown resource is -32002", missing.get("error", {}).get("code") == -32002)
        empty = mcp.call("find_by_id", {"projectName": "nope_project", "collectionName": "nope", "_id": "x"})
        check("a refused read is an error result", is_error(empty))
    finally:
        code = mcp.close()
    check("EOF on stdin exits 0", code == 0, detail=f"exit {code}")
    every_line_is_rpc = all(json.loads(line).get("jsonrpc") == "2.0" for line in mcp.stdout_lines if line)
    check("stdout carries only JSON-RPC lines", every_line_is_rpc)


def test_new_app_end_to_end(cwd: str, port: int, http_port: int):
    section("MCP: a new app end to end, as admin")
    site_root = os.path.join(cwd, "mcp_site")
    files = write_site(site_root)
    mcp = McpProcess(cwd, port, local_root=cwd)
    try:
        check_tool_ok("create_project", mcp.call("create_project", {"projectName": PROJECT}))
        check_tool_ok("create_collection", mcp.call("create_collection", {"projectName": PROJECT,
                                                                          "collectionName": "todos"}))
        check_tool_ok("save_schema", mcp.call("save_schema", {
            "projectName": PROJECT, "collectionName": "todos",
            "schema": {"type": "object", "required": ["title"], "properties": {"title": {"type": "string"}}}}))
        check_tool_ok("create_index", mcp.call("create_index", {"projectName": PROJECT, "collectionName": "todos",
                                                                "fieldNames": ["title", "done"]}))
        check_tool_ok("bulk_save", mcp.call("bulk_save", {
            "projectName": PROJECT, "collectionName": "todos",
            "objects": [{"_id": "t1", "title": "write", "done": False}, {"_id": "t2", "title": "ship", "done": True}]}))
        check_tool_refused("bulk_save with failOnUpdate refuses an existing id",
                           mcp.call("bulk_save", {"projectName": PROJECT, "collectionName": "todos",
                                                  "failOnUpdate": True,
                                                  "objects": [{"_id": "t1", "title": "x"}]}), "409-18")
        rows = wire(mcp.call("aggregate", {"projectName": PROJECT, "collectionName": "todos", "aggregationSteps": [
            {"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "done", "value": True}}]}))
        check("aggregate finds the done todo", [r["_id"] for r in rows.get("results", [])] == ["t2"], detail=str(rows))
        check_tool_refused("the schema refuses a todo without a title",
                           mcp.call("save", {"projectName": PROJECT, "collectionName": "todos",
                                             "object": {"_id": "t3"}}), "400-")
        changed = wire(mcp.call("save", {"projectName": PROJECT, "collectionName": "todos", "_id": "t1",
                                         "set": [{"fieldName": "seen", "operator": {"type": "SUM",
                                                                                    "operands": ["seen", 1]}}]}))
        check("save changes one field of a document", changed.get("updatedCount") == 1, detail=str(changed))
        check_tool_refused("a sum over text is refused",
                           mcp.call("save", {"projectName": PROJECT, "collectionName": "todos", "_id": "t1",
                                             "set": [{"fieldName": "title", "operator": {
                                                 "type": "SUM", "operands": ["title", 1]}}]}), "400-60")
        found = wire(mcp.call("find_by_id", {"projectName": PROJECT, "collectionName": "todos", "_id": "t1"}))
        check("and the document keeps its other fields",
              found.get("object") == {"_id": "t1", "title": "write", "done": False, "seen": 1}, detail=str(found))
        check_tool_ok("save_procedure", mcp.call("save_procedure", {"projectName": PROJECT, "name": "listTodos",
                                                                    "script": LIST_TODOS}))
        check_tool_ok("save_shared_module", mcp.call("save_shared_module", {
            "name": "mcp_helpers", "script": "export const shout = (s) => s.toUpperCase();",
            "projects": [PROJECT]}))
        shared = wire(mcp.call("list_shared_modules", {"projectName": PROJECT, "includeSource": True}))
        check("list_shared_modules returns what save_shared_module stored",
              [m.get("name") for m in shared.get("sharedModules", [])] == ["mcp_helpers"]
              and "shout" in shared["sharedModules"][0].get("source", ""), detail=str(shared))
        ran = wire(mcp.call("run_script", {"projectName": PROJECT,
                                           "script": "import { shout } from 'shared/mcp_helpers'; return shout('hi');"}))
        check("a script imports the shared module", ran.get("result") == "HI", detail=str(ran))
        check_tool_ok("save_entrypoint", mcp.call("save_entrypoint", {
            "projectName": PROJECT, "name": "listTodos", "method": "GET", "path": "/todos",
            "procedureName": "listTodos"}))
        status, body = http_get(http_port, f"/{PROJECT}/todos")
        listed = json.loads(body) if status == 200 else []
        check("GET /todos runs the procedure", status == 200 and sorted(r["_id"] for r in listed) == ["t1", "t2"],
              detail=f"{status} {body[:200]!r}")
        check_http_request_tool(mcp, http_port)
        check_tool_ok("save_entrypoint with live", mcp.call("save_entrypoint", {
            "projectName": PROJECT, "name": "todosLive", "method": "GET", "path": "/todos/live",
            "procedureName": "listTodos", "live": True}))
        closed = wire(mcp.call("close_live_streams", {"projectName": PROJECT, "entrypointName": "todosLive"}))
        check("close_live_streams answers the count closed", closed.get("closed") == 0, detail=str(closed))
        check_tool_ok("write_file", mcp.call("write_file", {"projectName": PROJECT, "path": "/notes/readme.txt",
                                                            "content": "hello", "encoding": "utf8"}))
        check_tool_ok("upload_folder", mcp.call("upload_folder", {"localPath": "mcp_site", "projectName": PROJECT,
                                                                  "remotePath": "/public"}))
        check_tool_ok("save_static_mount", mcp.call("save_static_mount", {
            "projectName": PROJECT, "name": "site", "pathPrefix": "/", "folder": "/public"}))
        status, body = http_get(http_port, f"/{PROJECT}/")
        check("the mount serves index.html", status == 200 and body == files["index.html"], detail=f"{status}")
        status, body = http_get(http_port, f"/{PROJECT}/img/dot.bin")
        check("the mount serves a nested binary asset byte for byte", status == 200 and body == files["img/dot.bin"],
              detail=f"{status}")
        copy = os.path.join(cwd, "mcp_copy")
        check_tool_ok("download_folder", mcp.call("download_folder", {"remotePath": "/public", "projectName": PROJECT,
                                                                      "localPath": "mcp_copy"}))
        for relative, content in files.items():
            with open(os.path.join(copy, *relative.split("/")), "rb") as fp:
                check(f"downloaded {relative} matches", fp.read() == content)
        check_tool_ok("download_file", mcp.call("download_file", {"projectName": PROJECT,
                                                                  "remotePath": "/notes/readme.txt",
                                                                  "localPath": "mcp_readme.txt"}))
        with open(os.path.join(cwd, "mcp_readme.txt"), "rb") as fp:
            check("download_file writes the file", fp.read() == b"hello")
        outside = mcp.call("upload_folder", {"localPath": "../", "projectName": PROJECT, "remotePath": "/x"})
        check("a path above the local root is refused", is_error(outside) and "local root" in text(outside))
        if not bu.WINDOWS:
            secret = tempfile.mkdtemp(prefix="mcp-secret-")
            with open(os.path.join(secret, "key.txt"), "w") as fp:
                fp.write("secret")
            leaky = os.path.join(cwd, "mcp_leaky")
            os.makedirs(leaky, exist_ok=True)
            os.symlink(os.path.join(secret, "key.txt"), os.path.join(leaky, "key.txt"))
            refused = mcp.call("upload_folder", {"localPath": "mcp_leaky", "projectName": PROJECT,
                                                 "remotePath": "/leak"})
            check("a symlinked file pointing outside the root is refused", is_error(refused))
            stat = wire(mcp.call("stat_file", {"projectName": PROJECT, "path": "/leak"}))
            check("nothing was uploaded from it", stat.get("status") != "OK", detail=str(stat))
            shutil.rmtree(secret, ignore_errors=True)
        missing = mcp.call("find_by_id", {"projectName": PROJECT, "collectionName": "todos", "_id": "nope"})
        check("a missing id is an empty result, not an error", not is_error(missing))
        check_tool_ok("start_transaction", mcp.call("start_transaction"))
        check_tool_ok("save inside the transaction", mcp.call("save", {
            "projectName": PROJECT, "collectionName": "todos", "object": {"_id": "t9", "title": "tx"}}))
        check_tool_refused("save_procedure inside a transaction is 409-6",
                           mcp.call("save_procedure", {"projectName": PROJECT, "name": "inTransaction",
                                                      "script": "return 1;"}),
                           "409-6")
        session = json.loads(text(mcp.call("session_info")))
        check("session_info shows the open transaction", session.get("transactionOpen") is True, detail=str(session))
        check_tool_ok("commit_transaction", mcp.call("commit_transaction"))
        with Conn.authenticated(port=port) as conn:
            check_status("the committed document is visible", conn.send({
                "type": "FIND_BY_ID", "projectName": PROJECT, "collectionName": "todos", "_id": "t9"}), "OK")
    finally:
        mcp.close()


def create_user(port: int, name: str, project_perms: dict, script_perms: dict):
    with Conn.authenticated(port=port) as conn:
        check_status(f"create {name}", conn.send({
            "type": "CREATE_USER", "username": name, "password": USER_PASSWORD, "admin": False,
            "globalPermissions": [], "projectPermissions": project_perms, "collectionPermissions": {},
            "scriptPermissions": script_perms}), "OK")


def test_permissions_are_the_servers(cwd: str, port: int):
    section("MCP: permissions are enforced by the server")
    create_user(port, READER, {PROJECT: "READ"}, {})
    create_user(port, RUNNER, {PROJECT: "READ"}, {PROJECT: "RUN"})
    reader = McpProcess(cwd, port, user=READER, password=USER_PASSWORD, local_root=cwd)
    try:
        names = tool_names(reader)
        check("a non-admin does not see create_user", "create_user" not in names)
        check("a non-admin does not see the shared-module write tools",
              not ({"save_shared_module", "delete_shared_module"} & names))
        check("a non-admin sees list_shared_modules", "list_shared_modules" in names)
        listed = wire(reader.call("list_shared_modules", {}))
        check("the reader lists the module shared with their project",
              [m.get("name") for m in listed.get("sharedModules", [])] == ["mcp_helpers"], detail=str(listed))
        check_tool_refused("a hidden save_shared_module called by name is refused by the server",
                           reader.call("save_shared_module", {"name": "mcp_sneaky", "script": "export const x = 1;",
                                                              "allProjects": True}), "403-")
        check("a non-admin still sees the data tools", {"aggregate", "save", "save_entrypoint"} <= names)
        rows = wire(reader.call("aggregate", {"projectName": PROJECT, "collectionName": "todos",
                                              "aggregationSteps": [{"type": "COUNT"}]}))
        check("READ lets the reader aggregate", rows.get("status") == "OK", detail=str(rows))
        check_tool_refused("READ refuses bulk_save", reader.call("bulk_save", {
            "projectName": PROJECT, "collectionName": "todos", "objects": [{"_id": "r1", "title": "no"}]}), "403-")
        check_tool_refused("no script grant refuses save_procedure", reader.call("save_procedure", {
            "projectName": PROJECT, "name": "sneaky", "script": "return 1;"}), "403-")
        check_tool_refused("no global grant refuses create_project",
                           reader.call("create_project", {"projectName": "mcp_forbidden"}), "403-")
        check_tool_refused("a non-owner cannot drop the project",
                           reader.call("drop_project", {"projectName": PROJECT}), "403-")
        check_tool_refused("a hidden admin tool called by name is refused by the server",
                           reader.call("create_user", {"username": "mcp_sneaky", "password": "Sneaky-pass-1"}),
                           "403-")
        check_tool_refused("the reader cannot upload into the project", reader.call("write_file", {
            "projectName": PROJECT, "path": "/x.txt", "content": "x", "encoding": "utf8"}), "403-")
    finally:
        reader.close()
    with Conn.authenticated(port=port) as conn:
        check_status("nothing the reader tried was written", conn.send({
            "type": "FIND_BY_ID", "projectName": PROJECT, "collectionName": "todos", "_id": "r1"}), "NOT_FOUND")
        procedures = conn.send({"type": "LIST_PROCEDURES", "projectName": PROJECT}).get("procedures") or []
        check("no procedure was saved by the reader", all(p.get("name") != "sneaky" for p in procedures))
        projects = conn.send({"type": "LIST_PROJECTS"}).get("projects") or []
        check("the forbidden project does not exist and the app still does",
              "mcp_forbidden" not in str(projects) and PROJECT in str(projects), detail=str(projects))
        check_status("the hidden-tool user was not created", conn.send({
            "type": "LIST_USERS", "aggregationSteps": [{"type": "FILTER", "operator": {
                "fieldOperatorType": "EQUALS", "field": "username", "value": "mcp_sneaky"}}]}), "NOT_FOUND")
    runner = McpProcess(cwd, port, user=RUNNER, password=USER_PASSWORD, local_root=cwd)
    try:
        check_tool_ok("script RUN allows call_procedure", runner.call("call_procedure", {
            "projectName": PROJECT, "procedureName": "listTodos"}))
        check_tool_refused("script RUN refuses save_entrypoint", runner.call("save_entrypoint", {
            "projectName": PROJECT, "name": "runnerRoute", "method": "GET", "path": "/runner",
            "procedureName": "listTodos"}),
                           "403-")
    finally:
        runner.close()


def _listed_resources(mcp: McpProcess, include_values: bool) -> dict:
    reply = wire(mcp.call("list_resources", {"projectName": PROJECT, "includeValues": include_values}))
    return {resource.get("name"): resource for resource in reply.get("resources") or []}


def test_resources(cwd: str, port: int):
    section("MCP: project resources")
    mcp = McpProcess(cwd, port)
    try:
        check_tool_ok("save_resource saves a config", mcp.call("save_resource", {
            "projectName": PROJECT, "name": "mcpFlags", "kind": "config", "value": {"beta": True},
            "description": "flags"}))
        check_tool_ok("save_resource saves a secret", mcp.call("save_resource", {
            "projectName": PROJECT, "name": "mcpKey", "kind": "secret", "value": MCP_SECRET_VALUE}))
        check_tool_ok("save_resource saves a service", mcp.call("save_resource", {
            "projectName": PROJECT, "name": "mcpCounter", "kind": "service", "source": COUNTER_SOURCE,
            "options": {"callTimeoutMs": 5000}}))
        reply = mcp.call("list_resources", {"projectName": PROJECT, "includeValues": True})
        listed = {resource.get("name"): resource for resource in wire(reply).get("resources") or []}
        check("list_resources returns the config's value", listed.get("mcpFlags", {}).get("value") == {"beta": True},
              detail=str(listed.get("mcpFlags")))
        check("list_resources says the secret is set without its value",
              listed.get("mcpKey", {}).get("hasValue") is True and MCP_SECRET_VALUE not in text(reply),
              detail=str(listed.get("mcpKey")))
        check("list_resources returns the service's exports", listed.get("mcpCounter", {}).get("exports") == ["next"],
              detail=str(listed.get("mcpCounter")))
        ran = wire(mcp.call("run_script", {"projectName": PROJECT, "script": USE_RESOURCES}))
        check("a script reads the config and the secret and calls the service",
              ran.get("result") == [True, True, 1, 2], detail=str(ran))
        check_tool_refused("save_resource refuses a kind change", mcp.call("save_resource", {
            "projectName": PROJECT, "name": "mcpFlags", "kind": "secret", "value": "x"}), "400-58")
        check_tool_ok("delete_resource deletes the service", mcp.call("delete_resource", {
            "projectName": PROJECT, "name": "mcpCounter"}))
        check("the service is gone", "mcpCounter" not in _listed_resources(mcp, False))
        check_tool_refused("delete_resource of an unknown name is 404-16", mcp.call("delete_resource", {
            "projectName": PROJECT, "name": "mcpCounter"}), "404-16")
    finally:
        mcp.close()
    runner = McpProcess(cwd, port, user=RUNNER, password=USER_PASSWORD)
    try:
        check("script RUN lists resources without values", set(_listed_resources(runner, False)) >= {
            "mcpFlags", "mcpKey"})
        check_tool_refused("includeValues without script MANAGE is 403-6", runner.call("list_resources", {
            "projectName": PROJECT, "includeValues": True}), "403-6")
        check_tool_refused("script RUN refuses save_resource", runner.call("save_resource", {
            "projectName": PROJECT, "name": "mcpSneaky", "kind": "config", "value": 1}), "403-")
    finally:
        runner.close()


def test_login_refused(cwd: str, port: int):
    section("MCP: a refused login")
    mcp = McpProcess(cwd, port, user=READER, password="Wrong-pass-123")
    code = mcp.process.wait(timeout=REPLY_TIMEOUT_S)
    stderr = mcp.stderr.read().decode("utf-8", "replace")
    mcp.stdin.close()
    check("stdout ends", mcp.lines.get(timeout=REPLY_TIMEOUT_S) is None)
    check("a wrong password exits 3", code == 3, detail=f"exit {code}")
    check("the refusal goes to stderr", "authentication refused" in stderr, detail=stderr[:200])
    check("nothing is written to stdout", mcp.stdout_lines == [])


def drop_what_the_cases_made(port: int):
    with Conn.authenticated(port=port) as conn:
        conn.send({"type": "DELETE_SHARED_MODULE", "name": "mcp_helpers"})
        conn.send({"type": "DROP_PROJECT", "projectName": PROJECT})
        for user in (READER, RUNNER):
            conn.send({"type": "DELETE_USER", "username": user})


def test_mcp(port: int, http_port: int):
    cwd = os.path.realpath(tempfile.mkdtemp(prefix="mpp-mcp-cwd-"))
    try:
        test_handshake_and_catalogue(cwd, port)
        test_new_app_end_to_end(cwd, port, http_port)
        test_permissions_are_the_servers(cwd, port)
        test_resources(cwd, port)
        test_login_refused(cwd, port)
    finally:
        drop_what_the_cases_made(port)
        shutil.rmtree(cwd, ignore_errors=True)
