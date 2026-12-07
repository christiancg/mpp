import base_utils as bu
from base_utils import check, check_result, section

CONSOLE = """console.group("outer");
console.count();
console.count();
console.groupEnd();
console.assert(1 > 2, "math");
return "logged";"""

CONSOLE_MORE = """console.table([1]);
console.log(Symbol("s"));
console.time("t");
console.timeEnd("t");
return "logged";"""

WEB_ARGUMENTS = """const names = [];
for (const call of [() => new Headers().append("a"), () => new URLSearchParams().get(),
    () => new EventTarget().addEventListener("x", 5), () => new Response("a", 5), () => structuredClone(() => 1),
    () => structuredClone()]) {
    try { call(); names.push("ok"); } catch (e) { names.push(e.name); }
}
return names;"""

ENUMERATION = """const bytes = new Uint8Array([1, 2]);
const date = new Date(0);
date.tag = "x";
const keys = [];
for (const key in date) keys.push(key);
return [Object.keys(bytes), JSON.stringify(bytes), keys, Event.AT_TARGET, DOMException.ABORT_ERR,
    new Request("https://example.com/").mode];"""

NODE_EDGES = """import fs from "fs";
import querystring from "querystring";
import util from "util";
const out = [fs.existsSync(""), util.format(), querystring.unescapeBuffer("a%20b").toString("hex")];
for (const call of [() => fs.statSync(""), () => fs.readFile(5, () => undefined), () => Buffer.from("ab").toString(5)]) {
    try { call(); out.push("ok"); } catch (e) { out.push(e.code); }
}
out.push(Buffer.from("ab", null).toString());
return out;"""


def run(conn: bu.Conn, script: str, project: str) -> dict:
    return conn.send({"type": "RUN_SCRIPT", "projectName": project, "script": script})


def test_edge_cases(conn: bu.Conn, project: str):
    section("Edge cases: console, web argument checks, enumeration and Node parity")
    response = run(conn, CONSOLE, project)
    check_result("the whole console surface runs", response, "logged")
    logs = response.get("logs") or []
    check("… and its lines carry group indentation, counters and assertions",
          logs == ["outer", "  default: 1", "  default: 2", "Assertion failed: math"], f"{logs}")
    more = run(conn, CONSOLE_MORE, project).get("logs") or []
    check("… table and symbols print, and timeEnd reports milliseconds",
          more[:2] == ["1", "Symbol(s)"] and len(more) == 3 and more[2].startswith("t: ") and more[2].endswith("ms"),
          f"{more}")
    check_result("web methods require their arguments and structuredClone fails with DataCloneError",
                 run(conn, WEB_ARGUMENTS, project),
                 ["TypeError", "TypeError", "TypeError", "TypeError", "DataCloneError", "TypeError"])
    check_result("typed arrays and exotic objects enumerate like every engine, and the web constants exist",
                 run(conn, ENUMERATION, project), [["0", "1"], '{"0":1,"1":2}', ["tag"], 2, 20, "cors"])
    check_result("fs, util, querystring and Buffer follow Node on edge inputs",
                 run(conn, NODE_EDGES, project),
                 [False, "", "612062", "ENOENT", "ERR_INVALID_ARG_TYPE", "ERR_UNKNOWN_ENCODING", "ab"])
