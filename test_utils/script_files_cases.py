import base64
import hashlib

import base_utils as bu
from base_utils import check, check_field, check_result, check_status, section

LARGE_WRITE_BYTES = 20 * 1024 * 1024
OVERSIZED_WRITE_BYTES = 26 * 1024 * 1024
FILES_MAX_FILE_SIZE = "24Mb"
FILES_MAX_ENTRIES = 40
MAX_REQUEST_SIZE = "1Mb"
MAX_MEMORY_BYTES = 128 * 1024 * 1024
READER = "fs_script_reader"
READER_PASSWORD = "password1234"


def settings() -> dict:
    return {"maxRequestSize": MAX_REQUEST_SIZE, "filesMaxFileSize": FILES_MAX_FILE_SIZE,
            "filesMaxEntriesPerProject": FILES_MAX_ENTRIES, "filesMaxReadBytes": "4Mb",
            "scriptMaxMemoryBytes": MAX_MEMORY_BYTES, "scriptTimeoutMs": 60_000, "triggersEnabled": True}


def run(conn: bu.Conn, project: str, script: str) -> dict:
    return conn.send({"type": "RUN_SCRIPT", "projectName": project, "script": script}, timeout=120)


def read_whole(conn: bu.Conn, project: str, path: str) -> bytes:
    parts, offset = [], 0
    while True:
        window = conn.send({"type": "READ_FILE", "projectName": project, "path": path, "offset": offset})
        data = base64.b64decode(window.get("content") or "")
        parts.append(data)
        offset += len(data)
        if window.get("eof") or not data:
            return b"".join(parts)


def test_fs_round_trip(conn: bu.Conn, project: str):
    section("fs: write, read, append, stat, list, mkdir, rename, delete")
    check_result("one script walks the whole surface", run(conn, project, """
        import fs from "fs";
        fs.mkdirSync("/notes/2026", { recursive: true });
        fs.writeFileSync("/notes/2026/a.txt", "hello");
        fs.appendFileSync("notes/2026/a.txt", " world");
        const text = fs.readFileSync("/notes/2026/a.txt", "utf8");
        const stat = fs.statSync("/notes/2026/a.txt");
        fs.renameSync("/notes/2026/a.txt", "/notes/b.txt");
        const listed = fs.readdirSync("/notes", { recursive: true });
        fs.rmSync("/notes/2026", { recursive: true });
        const after = fs.readdirSync("/notes");
        return { text, size: stat.size, isFile: stat.isFile(), listed, after,
                 exists: fs.existsSync("/notes/2026/a.txt") };
    """), {"text": "hello world", "size": 11, "isFile": True, "listed": ["2026", "b.txt"],
           "after": ["b.txt"], "exists": False})
    check_result("the promise and callback forms agree", run(conn, project, """
        import fs from "fs";
        import fsp from "node:fs/promises";
        const viaPromise = await fsp.readFile("/notes/b.txt", "utf8");
        const viaCallback = await new Promise(r => fs.readFile("/notes/b.txt", "utf8", (err, t) => r(t)));
        return [viaPromise, viaCallback];
    """), ["hello world", "hello world"])


def test_fs_errors(conn: bu.Conn, project: str, quota_project: str):
    section("fs: one error per mapped code")
    check_result("Node codes and messages", run(conn, project, """
        import fs from "fs";
        import db from "db";
        fs.mkdirSync("/err/full", { recursive: true });
        fs.writeFileSync("/err/full/x", "x");
        fs.writeFileSync("/err/file", "x");
        const out = {};
        const attempt = (name, call) => { try { call(); out[name] = "no error"; } catch (e) { out[name] = e.code; } };
        attempt("missing", () => fs.readFileSync("/err/missing"));
        attempt("exclusive", () => fs.writeFileSync("/err/file", "y", { flag: "wx" }));
        attempt("folder read", () => fs.readFileSync("/err"));
        attempt("under a file", () => fs.mkdirSync("/err/file/sub"));
        attempt("not empty", () => fs.rmdirSync("/err/full"));
        attempt("bad name", () => fs.writeFileSync("/err/a*b", "x"));
        attempt("case collision", () => fs.writeFileSync("/err/FILE", "x"));
        attempt("too big", () => fs.writeFileSync("/err/big", Buffer.alloc(%d)));
        db.transaction(() => attempt("in a transaction", () => fs.writeFileSync("/err/tx", "x")));
        try { fs.readFileSync("/err/missing"); } catch (e) { out.message = e.message; out.errno = e.errno; }
        return out;
    """ % OVERSIZED_WRITE_BYTES), {"missing": "ENOENT", "exclusive": "EEXIST", "folder read": "EISDIR",
                                   "under a file": "ENOTDIR", "not empty": "ENOTEMPTY", "bad name": "EINVAL",
                                   "case collision": "EEXIST", "too big": "EFBIG", "in a transaction": "EPERM",
                                   "message": "ENOENT: no such file or directory, open '/err/missing'", "errno": -2})
    check_result("the entries quota is ENOSPC", run(conn, quota_project, """
        import fs from "fs";
        for (let i = 0; i < %d; i++) {
            try { fs.writeFileSync("/q" + i, ""); } catch (e) { return [e.code, i]; }
        }
        return "no quota";
    """ % (FILES_MAX_ENTRIES + 5)), ["ENOSPC", FILES_MAX_ENTRIES])


def test_fs_large_write(conn: bu.Conn, project: str):
    section(f"fs: a {LARGE_WRITE_BYTES // (1024 * 1024)} MB write goes up in chunks (maxRequestSize {MAX_REQUEST_SIZE})")
    reply = run(conn, project, """
        import fs from "fs";
        const bytes = Buffer.alloc(%d);
        for (let i = 0; i < bytes.length; i += 4096) bytes[i] = (i / 4096) %% 251;
        fs.mkdirSync("/large", { recursive: true });
        fs.writeFileSync("/large/blob.bin", "stale");
        fs.writeFileSync("/large/blob.bin", bytes);
        return fs.readdirSync("/large");
    """ % LARGE_WRITE_BYTES)
    check_result("the hidden upload sibling is gone", reply, ["blob.bin"])
    expected = bytearray(LARGE_WRITE_BYTES)
    for i in range(0, LARGE_WRITE_BYTES, 4096):
        expected[i] = (i // 4096) % 251
    check_field("STAT_FILE reports the whole size", conn.send(
        {"type": "STAT_FILE", "projectName": project, "path": "/large/blob.bin"}), "size", LARGE_WRITE_BYTES)
    back = read_whole(conn, project, "/large/blob.bin")
    check("READ_FILE window by window returns exactly the script's bytes",
          hashlib.sha256(back).hexdigest() == hashlib.sha256(bytes(expected)).hexdigest(), f"got {len(back)} bytes")
    check_result("the script reads it back through the windows", run(conn, project, """
        import fs from "fs";
        const back = fs.readFileSync("/large/blob.bin");
        return [back.length, back[4096 * 7], back[1]];
    """), [LARGE_WRITE_BYTES, 7, 0])


def test_fs_read_only_user(conn: bu.Conn, project: str):
    section("fs: a read-only user's script")
    conn.send({"type": "DELETE_USER", "username": READER})
    check_status("create the reader", conn.send({
        "type": "CREATE_USER", "username": READER, "password": READER_PASSWORD, "admin": False,
        "globalPermissions": [], "projectPermissions": {project: "READ"}, "collectionPermissions": {},
        "scriptPermissions": {project: True}}), "OK")
    with bu.Conn.authenticated(READER, READER_PASSWORD) as reader:
        check_result("reads, and is refused writes with EACCES", run(reader, project, """
            import fs from "fs";
            const text = fs.readFileSync("/notes/b.txt", "utf8");
            try { fs.writeFileSync("/notes/b.txt", "x"); return "wrote"; } catch (e) { return [text, e.code]; }
        """), ["hello world", "EACCES"])
    conn.send({"type": "DELETE_USER", "username": READER})


def test_buffer_and_path(conn: bu.Conn, project: str, collection: str):
    section("Buffer and path")
    check_status("seed two files", conn.send({"type": "WRITE_FILE", "projectName": project, "path": "/bp/one.bin",
                                              "content": base64.b64encode(b"\x01\x02").decode()}), "OK")
    conn.send({"type": "WRITE_FILE", "projectName": project, "path": "/bp/two.bin",
               "content": base64.b64encode(b"\xfe\xff").decode()})
    check_result("concat two reads, render hex, write to a joined path", run(conn, project, """
        import fs from "fs";
        import path from "path";
        const joined = Buffer.concat([fs.readFileSync("/bp/one.bin"), fs.readFileSync("/bp/two.bin")]);
        const target = path.join("/bp", "out", "..", "joined.txt");
        fs.writeFileSync(target, joined.toString("hex"));
        return [target, joined.readUInt16BE(2)];
    """), ["/bp/joined.txt", 65279])
    check("the hex lands as a file a client reads", read_whole(conn, project, "/bp/joined.txt") == b"0102feff", "")
    check_status("seed an empty file", conn.send({"type": "WRITE_FILE", "projectName": project,
                                                  "path": "/bp/empty.bin", "content": ""}), "OK")
    check_result("concat keeps every byte around empty parts", run(conn, project, """
        import fs from "fs";
        let joined = Buffer.alloc(0);
        for (const name of ["empty.bin", "one.bin", "empty.bin", "two.bin"]) {
            joined = Buffer.concat([joined, fs.readFileSync("/bp/" + name)]);
        }
        return joined.toString("hex");
    """), "0102feff")
    check_status("a procedure for the before trigger", conn.send({
        "type": "SAVE_PROCEDURE", "projectName": project, "name": "fs_encode_trigger",
        "script": "export default function (document) {"
                  " return { ...document, encoded: Buffer.from(document.text).toString('base64') }; }"}), "OK")
    check_status("a before trigger that uses Buffer", conn.send({
        "type": "SAVE_TRIGGER", "projectName": project, "collectionName": collection, "name": "fs_encode",
        "events": ["CREATED", "UPDATED"], "procedureName": "fs_encode_trigger", "timing": "before"}), "OK")
    check_status("save through the before trigger", conn.send({
        "type": "SAVE", "projectName": project, "collectionName": collection,
        "object": {"_id": "buf1", "text": "hi there"}}), "OK")
    check_field("the before trigger encoded it", conn.send({"type": "FIND_BY_ID", "projectName": project,
                                                  "collectionName": collection, "_id": "buf1"}),
                "object.encoded", "aGkgdGhlcmU=")
    check_status("drop the before trigger", conn.send({"type": "DELETE_TRIGGER", "projectName": project,
                                             "collectionName": collection, "name": "fs_encode"}), "OK")


def run_all(conn: bu.Conn, project: str, quota_project: str, collection: str):
    test_fs_round_trip(conn, project)
    test_fs_errors(conn, project, quota_project)
    test_fs_large_write(conn, project)
    test_fs_read_only_user(conn, project)
    test_buffer_and_path(conn, project, collection)
