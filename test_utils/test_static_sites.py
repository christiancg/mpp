import base64
import hashlib
import json
import os
import struct
import subprocess
import sys
import tempfile
import zlib

import base_utils as bu
import http_utils as hu
from base_utils import check, check_code, check_status, section

HOST = "127.0.0.1"
PORT = int(os.environ.get("STATIC_SITES_TEST_PORT", "9463"))
HTTP_PORT = int(os.environ.get("STATIC_SITES_HTTP_PORT", "9464"))
ADMIN_USERNAME = "admin"
PROJECT = "ss_site_project"
TEAM = "ss_team_project"
USER_PASSWORD = "password123"
CLIENT_TIMEOUT_S = 120
DEFINER = "ss_mount_definer"
SITE_HOST = "site.example.test"
TEAM_HOST = "team.example.test"
BASE = f"/{PROJECT}"
WINDOW = 256 * 1024
BIG_SIZE = 1024 * 1024 + 4321
INDEX = b"<!doctype html><title>shop</title><div id=app></div>"
APP_JS = b"console.log('the shop app');\n" * 40
APP_JS_BR = bytes([0x1b, 0x2f, 0x00, 0xf8]) + os.urandom(64)
GUIDE = b"<h1>guide</h1>"
README = b"read me from the docs mount"
SECRET = b"never served"

bu.configure(host=HOST, port=PORT, username=ADMIN_USERNAME, password=bu.PASSWORD)

HTTP = hu.HttpTarget(HOST, HTTP_PORT)
request = HTTP.request
raw_socket = HTTP.raw_socket


def png_bytes() -> bytes:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff)
    rows = b"".join(b"\x00" + bytes((x * 31 + y * 17) % 256 for x in range(48)) for y in range(16))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 16, 16, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


LOGO = png_bytes()
BIG = os.urandom(BIG_SIZE)


class Conn(bu.Conn):
    def write(self, path, data: bytes, project=PROJECT) -> dict:
        return self.send({"type": "WRITE_FILE", "project": project, "path": path,
                          "content": base64.b64encode(data).decode()})

    def save_mount(self, name, prefix, directory, project=PROJECT, **extra) -> dict:
        payload = {"type": "SAVE_STATIC_MOUNT", "project": project, "name": name, "pathPrefix": prefix,
                   "directory": directory}
        payload.update(extra)
        return self.send(payload)

    def delete_mount(self, name, project=PROJECT) -> dict:
        return self.send({"type": "DELETE_STATIC_MOUNT", "project": project, "name": name})

    def list_mounts(self, project=PROJECT) -> dict:
        return self.send({"type": "LIST_STATIC_MOUNTS", "project": project})

    def mount(self, name, project=PROJECT) -> dict:
        listed = self.list_mounts(project).get("staticMounts") or []
        return next((entry for entry in listed if entry.get("name") == name), {})

    def expose(self, name, method, path, script) -> dict:
        return self.send({"type": "SAVE_ENTRYPOINT", "project": PROJECT, "name": name, "method": method,
                          "path": path, "procedure": {"name": name, "source": script}})

    def save_middleware(self, name, phase, script, match) -> dict:
        return self.send({"type": "SAVE_MIDDLEWARE", "project": PROJECT, "name": name, "phase": phase,
                          "procedure": {"name": f"{name}Mw", "source": script}, "match": match})

    def delete_middleware(self, name) -> dict:
        return self.send({"type": "DELETE_MIDDLEWARE", "project": PROJECT, "name": name})

    def version_of(self, path, project=PROJECT) -> str:
        return str(self.send({"type": "STAT_FILE", "project": project, "path": path}).get("version"))


def admin_conn() -> Conn:
    return Conn.authenticated()


def user_conn(username: str) -> Conn:
    return Conn.authenticated(username, USER_PASSWORD)


def write_config(work_dir: str, **overrides):
    settings = {
        "httpPort": HTTP_PORT, "httpIdleTimeoutMs": 500, "scriptsEnabled": True,
        "scriptInstructionBudget": 2_000_000_000, "scriptTimeoutMs": 20000, "maxConcurrentScriptsPerUser": 0,
        "maxConcurrentScriptsPerProject": 0,
    }
    settings.update(overrides)
    bu.write_config(work_dir, PORT, **settings)


def restart(proc, work_dir: str, log_path: str, **overrides):
    bu.stop_server(proc)
    write_config(work_dir, **overrides)
    return bu.start_server(work_dir, log_path)


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def first_response_of(*heads: str) -> tuple:
    with raw_socket() as sock:
        sock.sendall("".join(f"{head} HTTP/1.1\r\nHost: x\r\n\r\n" for head in heads).encode())
        received = hu.read_until_closed(sock, timeout=5)
    head, _, rest = received.partition(b"\r\n\r\n")
    return head.decode("latin-1"), rest


def header_of(head: str, name: str):
    for line in head.split("\r\n")[1:]:
        key, _, value = line.partition(":")
        if key.strip().lower() == name.lower():
            return value.strip()
    return None


def setup_data(conn: Conn):
    section("Setup: two projects and a small single-page app")
    for project in (PROJECT, TEAM):
        check_status(f"create {project}", conn.send({"type": "CREATE_PROJECT", "project": project}), "OK")
    files = {"/site/index.html": INDEX, "/site/app.js": APP_JS, "/site/app.js.br": APP_JS_BR,
             "/site/logo.png": LOGO, "/site/empty.txt": b"", "/site/big.bin": BIG, "/site/.secret": SECRET,
             "/site/guide/index.html": GUIDE, "/site/assets/style.css": b"body{}", "/docs/readme.txt": README,
             "/outside.txt": b"outside the site"}
    for path, data in files.items():
        check_status(f"write {path}", conn.write(path, data), "OK")
    check_status("write the team page", conn.write("/public/index.html", b"<h1>team</h1>", project=TEAM), "OK")


def test_mount_operations(conn: Conn):
    section("SAVE_STATIC_MOUNT, LIST_STATIC_MOUNTS and their refusals")
    saved = conn.save_mount("site", "/", "/site", fallbackFile="index.html", description="the shop")
    check("the site mount saves at version 1", saved.get("status") == "OK" and saved.get("version") == 1,
          f"got {saved}")
    check_status("a docs mount with its own cache policy", conn.save_mount(
        "docs", "/docs/", "/docs", cacheControl="public, max-age=60"), "OK")
    check_status("a raw mount without an index file", conn.save_mount("raw", "/raw", "/site", indexFile=""), "OK")
    site = conn.mount("site")
    expected = {"name": "site", "pathPrefix": "/", "directory": "/site", "indexFile": "index.html",
                "fallbackFile": "index.html", "cacheControl": "no-cache", "serveHidden": False, "enabled": True,
                "definer": ADMIN_USERNAME, "version": 1, "url": BASE}
    check("the listing carries every field and the url", all(site.get(k) == v for k, v in expected.items()),
          f"got {site}")
    docs = conn.mount("docs")
    check("a trailing slash is normalised away", docs.get("pathPrefix") == "/docs"
          and docs.get("url") == f"{BASE}/docs", f"got {docs}")
    check("an empty indexFile disables it", conn.mount("raw").get("indexFile") in (None, ""),
          f"got {conn.mount('raw')}")
    check_code("a second mount on / is 409-24", conn.save_mount("other", "/", "/docs"), "ERROR", "409-24")
    check_code("so is /docs written another way", conn.save_mount("other", "/docs/", "/site"), "ERROR", "409-24")
    for label, extra in (("a prefix without a slash", {"prefix": "docs"}),
                         ("a parameter in the prefix", {"prefix": "/{id}"}),
                         ("a directory above the root", {"directory": "/../x"}),
                         ("an empty cacheControl", {"cacheControl": ""}),
                         ("an index file that names the directory", {"indexFile": "/"})):
        fields = {"prefix": "/bad", "directory": "/site"}
        fields.update(extra)
        check_code(f"{label} is 400-53", conn.save_mount("bad", **fields), "ERROR", "400-53")
    check_status("saving it again bumps the version", conn.save_mount(
        "site", "/", "/site", fallbackFile="index.html", description="the shop"), "OK")
    check("to version 2", conn.mount("site").get("version") == 2, f"got {conn.mount('site')}")


def test_serving_the_site(conn: Conn):
    section("GET serves the index, the assets and the fallback, and keeps hidden or escaping paths out")
    reply = request("GET", f"{BASE}/")
    check("/ serves index.html", reply.status == 200 and reply.body == INDEX, f"got {reply.status} {reply.body!r}")
    check("as text/html", reply.headers.get("content-type", "").startswith("text/html"), f"got {reply.headers}")
    reply = request("GET", BASE)
    check("the project without a slash is 308 to the slash", reply.status == 308
          and reply.headers.get("location") == f"{BASE}/", f"got {reply.status} {reply.headers}")
    reply = request("GET", f"{BASE}/products/42?tab=specs")
    check("a deep link is served by the fallback with 200", reply.status == 200 and reply.body == INDEX,
          f"got {reply.status} {reply.body!r}")
    reply = request("GET", f"{BASE}/logo.png")
    check("a binary asset comes back byte for byte", reply.status == 200 and sha(reply.body) == sha(LOGO),
          f"got {reply.status} {len(reply.body)} bytes")
    check("as image/png", reply.headers.get("content-type") == "image/png", f"got {reply.headers}")
    headers = reply.headers
    check("with ETag, Last-Modified and Accept-Ranges", headers.get("etag") == f'"{conn.version_of("/site/logo.png")}"'
          and headers.get("last-modified", "").endswith("GMT") and headers.get("accept-ranges") == "bytes",
          f"got {headers}")
    check("with nosniff, Vary and the mount's Cache-Control", headers.get("x-content-type-options") == "nosniff"
          and headers.get("vary") == "Accept-Encoding" and headers.get("cache-control") == "no-cache",
          f"got {headers}")
    reply = request("GET", f"{BASE}/.secret")
    check("a hidden file is 404 even with a fallback", reply.status == 404 and SECRET not in reply.body,
          f"got {reply.status} {reply.body!r}")
    for label, path in (("an encoded slash inside a segment", f"{BASE}/guide%2Findex.html"),
                        ("an encoded climb out of the directory", f"{BASE}/%2E%2E/outside.txt"),
                        ("an encoded climb inside one segment", f"{BASE}/guide/..%2F..%2Foutside.txt")):
        reply = request("GET", path)
        check(f"{label} is 404", reply.status == 404, f"got {reply.status} {reply.body!r}")


def test_folders():
    section("A directory redirects to its slash, then serves its index")
    reply = request("GET", f"{BASE}/guide?from=nav")
    check("a directory without a slash is 308, keeping the query", reply.status == 308
          and reply.headers.get("location") == f"{BASE}/guide/?from=nav", f"got {reply.status} {reply.headers}")
    reply = request("GET", f"{BASE}/guide/")
    check("with the slash it serves the directory's index", reply.status == 200 and reply.body == GUIDE,
          f"got {reply.status} {reply.body!r}")
    reply = request("GET", f"{BASE}/raw/guide/")
    check("a mount without an index file never lists a directory", reply.status == 404, f"got {reply.status}")
    reply = request("GET", f"{BASE}/raw/app.js")
    check("but serves its files", reply.status == 200 and reply.body == APP_JS, f"got {reply.status}")


def test_longest_prefix_wins():
    section("The longest matching prefix serves the path")
    reply = request("GET", f"{BASE}/docs/readme.txt")
    check("/docs serves from its own directory", reply.status == 200 and reply.body == README,
          f"got {reply.status} {reply.body!r}")
    check("with its own Cache-Control", reply.headers.get("cache-control") == "public, max-age=60",
          f"got {reply.headers}")
    check("and a text type", reply.headers.get("content-type", "").startswith("text/plain"), f"got {reply.headers}")
    reply = request("GET", f"{BASE}/docs/missing.txt")
    check("a missing file under /docs is 404, not the site's fallback", reply.status == 404, f"got {reply.status}")


def test_conditional_requests(conn: Conn):
    section("ETag and Last-Modified answer 304")
    first = request("GET", f"{BASE}/app.js")
    etag = first.headers.get("etag")
    check("the asset carries a strong ETag", first.status == 200 and etag == f'"{conn.version_of("/site/app.js")}"',
          f"got {first.status} {first.headers}")
    reply = request("GET", f"{BASE}/app.js", headers={"If-None-Match": etag})
    check("If-None-Match with it is 304", reply.status == 304 and reply.body == b"", f"got {reply.status}")
    check("repeating the validators", reply.headers.get("etag") == etag, f"got {reply.headers}")
    reply = request("GET", f"{BASE}/app.js", headers={"If-None-Match": f'"0", W/{etag}'})
    check("a weak match in a list is 304 too", reply.status == 304, f"got {reply.status}")
    reply = request("GET", f"{BASE}/app.js", headers={"If-None-Match": '"0"'})
    check("another tag serves the file", reply.status == 200 and reply.body == APP_JS, f"got {reply.status}")
    reply = request("GET", f"{BASE}/app.js", headers={"If-Modified-Since": first.headers.get("last-modified", "")})
    check("If-Modified-Since its Last-Modified is 304", reply.status == 304, f"got {reply.status}")
    reply = request("GET", f"{BASE}/app.js", headers={"If-Modified-Since": "Mon, 01 Jan 2001 00:00:00 GMT"})
    check("an older date serves the file", reply.status == 200, f"got {reply.status}")


def test_ranges():
    section("Range answers 206, an unsatisfiable one 416")
    reply = request("GET", f"{BASE}/logo.png", headers={"Range": "bytes=0-9"})
    check("bytes=0-9 is 206 with the first ten bytes", reply.status == 206 and reply.body == LOGO[:10],
          f"got {reply.status} {reply.body!r}")
    check("and Content-Range", reply.headers.get("content-range") == f"bytes 0-9/{len(LOGO)}", f"got {reply.headers}")
    reply = request("GET", f"{BASE}/logo.png", headers={"Range": "bytes=-5"})
    check("a suffix range serves the last bytes", reply.status == 206 and reply.body == LOGO[-5:],
          f"got {reply.status}")
    reply = request("GET", f"{BASE}/logo.png", headers={"Range": f"bytes={len(LOGO)}-"})
    check("a start past the end is 416", reply.status == 416, f"got {reply.status}")
    check("with bytes */size", reply.headers.get("content-range") == f"bytes */{len(LOGO)}", f"got {reply.headers}")
    reply = request("GET", f"{BASE}/logo.png", headers={"Range": "bytes=0-1,4-5"})
    check("several ranges serve the whole file", reply.status == 200 and reply.body == LOGO, f"got {reply.status}")
    reply = request("GET", f"{BASE}/empty.txt")
    check("a zero-byte file is 200 with Content-Length 0", reply.status == 200 and reply.body == b""
          and reply.headers.get("content-length") == "0", f"got {reply.status} {reply.headers}")
    reply = request("GET", f"{BASE}/empty.txt", headers={"Range": "bytes=0-0"})
    check("any range of it is 416", reply.status == 416 and reply.headers.get("content-range") == "bytes */0",
          f"got {reply.status} {reply.headers}")


def test_large_file():
    section("A file larger than one window streams whole and by a range across the window edge")
    reply = request("GET", f"{BASE}/big.bin")
    check("the whole file comes back", reply.status == 200 and sha(reply.body) == sha(BIG),
          f"got {reply.status} {len(reply.body)} bytes")
    check("with its exact Content-Length", reply.headers.get("content-length") == str(BIG_SIZE), f"got {reply.headers}")
    start, end = WINDOW - 1000, WINDOW + 999
    reply = request("GET", f"{BASE}/big.bin", headers={"Range": f"bytes={start}-{end}"})
    check("a range across the 256 KiB edge is exact", reply.status == 206 and reply.body == BIG[start:end + 1],
          f"got {reply.status} {len(reply.body)} bytes")
    start, end = 100_000, 3 * WINDOW + 7
    reply = request("GET", f"{BASE}/big.bin", headers={"Range": f"bytes={start}-{end}"})
    check("a range over three windows is exact", reply.status == 206 and reply.body == BIG[start:end + 1],
          f"got {reply.status} {len(reply.body)} bytes")


def test_head():
    section("HEAD answers GET's headers and no body")
    head, rest = first_response_of(f"HEAD {BASE}/logo.png", f"GET {BASE}/empty.txt")
    check("HEAD is 200", head.startswith("HTTP/1.1 200"), f"got {head!r}")
    check("with the file's Content-Length", header_of(head, "Content-Length") == str(len(LOGO)), f"got {head!r}")
    check("and no body: the next response follows the head", rest.startswith(b"HTTP/1.1 200"), f"got {rest[:80]!r}")
    head, rest = first_response_of(f"HEAD {BASE}/big.bin", f"GET {BASE}/empty.txt")
    check("a streamed file's HEAD sends no body either", header_of(head, "Content-Length") == str(BIG_SIZE)
          and rest.startswith(b"HTTP/1.1 200"), f"got {head!r} {rest[:80]!r}")
    head, rest = first_response_of(f"HEAD {BASE}/.secret", f"GET {BASE}/empty.txt")
    check("a 404's HEAD sends no body", head.startswith("HTTP/1.1 404") and rest.startswith(b"HTTP/1.1 200"),
          f"got {head!r} {rest[:80]!r}")


def test_precompressed(conn: Conn):
    section("Accept-Encoding: br serves the .br sibling")
    reply = request("GET", f"{BASE}/app.js", headers={"Accept-Encoding": "gzip, br"})
    check("the .br bytes are served", reply.status == 200 and reply.body == APP_JS_BR, f"got {reply.body[:20]!r}")
    check("with Content-Encoding br and the original's type", reply.headers.get("content-encoding") == "br"
          and reply.headers.get("content-type", "").startswith("text/javascript"), f"got {reply.headers}")
    check("and the sibling's own ETag", reply.headers.get("etag") == f'"{conn.version_of("/site/app.js.br")}"',
          f"got {reply.headers}")
    reply = request("GET", f"{BASE}/app.js", headers={"Accept-Encoding": "br;q=0, gzip"})
    check("br refused and no .gz serves the file itself", reply.body == APP_JS
          and "content-encoding" not in reply.headers, f"got {reply.headers}")


def test_file_middleware_keeps_file_semantics(conn: Conn):
    section("An egress FILE middleware adds a header and the file keeps its ranges, validators, HEAD and .br")
    check_status("save the middleware", conn.save_middleware(
        "stampFiles", "EGRESS", 'import { next } from "middleware";\nnext({headers: {"x-guarded": "yes"}});',
        {"targets": ["FILE"]}), "OK")
    first = request("GET", f"{BASE}/app.js")
    check("the file is served whole with the header", first.status == 200 and first.body == APP_JS
          and first.headers.get("x-guarded") == "yes", f"got {first.status} {first.headers}")
    etag = first.headers.get("etag")
    reply = request("GET", f"{BASE}/app.js", headers={"If-None-Match": etag})
    check("If-None-Match is still 304", reply.status == 304 and reply.headers.get("x-guarded") == "yes",
          f"got {reply.status} {reply.headers}")
    reply = request("GET", f"{BASE}/logo.png", headers={"Range": "bytes=0-9"})
    check("Range is still 206 with the right bytes", reply.status == 206 and reply.body == LOGO[:10]
          and reply.headers.get("content-range") == f"bytes 0-9/{len(LOGO)}", f"got {reply.status} {reply.headers}")
    reply = request("GET", f"{BASE}/app.js", headers={"Accept-Encoding": "br"})
    check("the .br sibling is still chosen", reply.body == APP_JS_BR and reply.headers.get("content-encoding") == "br"
          and reply.headers.get("x-guarded") == "yes", f"got {reply.headers}")
    head, rest = first_response_of(f"HEAD {BASE}/logo.png", f"GET {BASE}/empty.txt")
    check("HEAD still sends no body", header_of(head, "Content-Length") == str(len(LOGO))
          and header_of(head, "x-guarded") == "yes" and rest.startswith(b"HTTP/1.1 200"), f"got {head!r}")
    check_status("delete the middleware", conn.delete_middleware("stampFiles"), "OK")


def test_entrypoint_wins(conn: Conn):
    section("An entrypoint under a mounted prefix wins")
    check_status("expose GET /api/hello", conn.expose("hello", "GET", "/api/hello", "return 'from the api';"), "OK")
    reply = request("GET", f"{BASE}/api/hello")
    check("the entrypoint answers, not the fallback", reply.status == 200 and reply.text() == "from the api",
          f"got {reply.status} {reply.body!r}")
    reply = request("POST", f"{BASE}/api/hello")
    check("another method keeps the entrypoint table's 405", reply.status == 405
          and reply.headers.get("allow") == "GET", f"got {reply.status} {reply.headers}")
    head, rest = first_response_of(f"HEAD {BASE}/api/hello", f"GET {BASE}/empty.txt")
    check("HEAD on the GET entrypoint's path is that 405 too, not the mount's fallback",
          head.startswith("HTTP/1.1 405") and header_of(head, "Allow") == "GET"
          and rest.startswith(b"HTTP/1.1 200"), f"got {head!r}")


def test_binary_entrypoint_bodies(conn: Conn):
    section("Entrypoints take and give bytes")
    upload = ('import fs from "fs";\nimport args from "args";\n'
              'const target = "/uploads/" + args.pathParams.name;\n'
              'fs.mkdirSync("/uploads", { recursive: true });\n'
              'fs.writeFileSync(target, args.body);\n'
              'return {status: 201, headers: {"content-type": "image/png",'
              ' "x-was-bytes": String(args.body instanceof Uint8Array)}, body: fs.readFileSync(target)};')
    check_status("expose an upload", conn.expose("upload", "POST", "/api/upload/{name}", upload), "OK")
    check_status("expose a download", conn.expose("download", "GET", "/api/download/{name}", (
        'import fs from "fs";\nimport args from "args";\nreturn fs.readFileSync("/uploads/" + args.pathParams.name);')),
        "OK")
    check_status("expose a body inspector", conn.expose("kind", "POST", "/api/kind", (
        'import args from "args";\n'
        'return args.body instanceof Uint8Array ? "bytes " + args.body.length : typeof args.body;')), "OK")
    reply = request("POST", f"{BASE}/api/upload/logo.png", body=LOGO,
                    headers={"Content-Type": "application/octet-stream"})
    check("the upload answers 201 with the envelope's type", reply.status == 201
          and reply.headers.get("content-type") == "image/png", f"got {reply.status} {reply.headers}")
    check("the script saw a Buffer", reply.headers.get("x-was-bytes") == "true", f"got {reply.headers}")
    check("and sent the image back byte for byte", sha(reply.body) == sha(LOGO), f"{len(reply.body)} bytes")
    stored = conn.send({"type": "READ_FILE", "project": PROJECT, "path": "/uploads/logo.png"})
    check("the stored file is the image", sha(base64.b64decode(stored.get("content") or "")) == sha(LOGO),
          f"got {stored.get('status')}")
    reply = request("GET", f"{BASE}/api/download/logo.png")
    check("a returned Buffer is sent raw as octet-stream", reply.status == 200 and sha(reply.body) == sha(LOGO)
          and reply.headers.get("content-type") == "application/octet-stream", f"got {reply.status} {reply.headers}")
    reply = request("POST", f"{BASE}/api/kind", body=b"\xff\xfe\x00")
    check("no Content-Type and invalid UTF-8 is bytes", reply.text() == "bytes 3", f"got {reply.body!r}")
    reply = request("POST", f"{BASE}/api/kind", body="hé".encode())
    check("no Content-Type and valid UTF-8 is a string", reply.text() == "string", f"got {reply.body!r}")
    reply = request("POST", f"{BASE}/api/kind", body=b"\xff", headers={"Content-Type": "image/png"})
    check("an image type is bytes", reply.text() == "bytes 1", f"got {reply.body!r}")
    reply = request("POST", f"{BASE}/api/kind", body=b"plain", headers={"Content-Type": "text/plain"})
    check("a text type is a string", reply.text() == "string", f"got {reply.body!r}")


def test_definer_losing_read(admin: Conn):
    section("A mount whose definer loses READ stops serving and is stored disabled")
    check_status("create a definer with READ and script MANAGE", admin.send({
        "type": "CREATE_USER", "username": DEFINER, "password": USER_PASSWORD, "admin": False,
        "projectPermissions": {TEAM: "READ"}, "scriptPermissions": {TEAM: "MANAGE"}}), "OK")
    with user_conn(DEFINER) as definer:
        check_status("the definer saves a mount", definer.save_mount("team", "/team", "/public", project=TEAM), "OK")
        check("it is listed with the definer", definer.mount("team", TEAM).get("definer") == DEFINER,
              f"got {definer.mount('team', TEAM)}")
    reply = request("GET", f"/{TEAM}/team/")
    check("while the definer reads the project the mount serves", reply.status == 200
          and reply.body == b"<h1>team</h1>", f"got {reply.status} {reply.body!r}")
    check_status("remove the definer's READ", admin.send({
        "type": "CHANGE_PERMISSIONS", "username": DEFINER, "admin": False, "globalPermissions": [],
        "projectPermissions": {}, "collectionPermissions": {}, "scriptPermissions": {TEAM: "MANAGE"}}), "OK")
    reply = request("GET", f"/{TEAM}/team/")
    check("the next request is 404", reply.status == 404, f"got {reply.status} {reply.body!r}")
    stored = admin.mount("team", TEAM)
    check("the mount is stored disabled", stored.get("enabled") is False, f"got {stored}")
    check("with the reason", "READ" in str(stored.get("disabledReason")), f"got {stored}")
    check("and stays 404", request("GET", f"/{TEAM}/team/").status == 404, "")


def test_host_mapping():
    section("httpHostProjects serves a mapped host at the root")
    reply = request("GET", "/app.js", headers={"Host": f"{SITE_HOST.upper()}:{HTTP_PORT}"})
    check("the mapped host serves /app.js from the project, case and port ignored", reply.status == 200
          and reply.body == APP_JS, f"got {reply.status} {reply.body[:40]!r}")
    reply = request("GET", "/", headers={"Host": f"{SITE_HOST}."})
    check("a trailing dot is ignored and / serves the index", reply.status == 200 and reply.body == INDEX,
          f"got {reply.status} {reply.body[:40]!r}")
    reply = request("GET", "/docs/readme.txt", headers={"Host": SITE_HOST})
    check("every mount of the project is reachable", reply.status == 200 and reply.body == README,
          f"got {reply.status}")
    reply = request("GET", "/api/hello", headers={"Host": SITE_HOST})
    check("entrypoints too", reply.status == 200 and reply.text() == "from the api", f"got {reply.status}")
    reply = request("GET", f"{BASE}/app.js", headers={"Host": "localhost"})
    check("an unmapped host keeps /{project}/...", reply.status == 200 and reply.body == APP_JS, f"got {reply.status}")
    reply = request("GET", "/team/", headers={"Host": TEAM_HOST})
    check("the other mapped project's disabled mount stays 404", reply.status == 404, f"got {reply.status}")


def jar_client(*args, stdin: bytes = b"") -> subprocess.CompletedProcess:
    command = ["java", "-jar", bu.JAR_PATH, *args, "--port", str(PORT), "--user", ADMIN_USERNAME,
               "--password", bu.PASSWORD]
    return subprocess.run(command, check=False, input=stdin, capture_output=True, timeout=CLIENT_TIMEOUT_S)


def test_a_restored_revoked_mount_stays_disabled(admin: Conn):
    section("A dump and restore keeps a revoked mount disabled")
    dumped = jar_client("--dump", "--projects", TEAM, "--no-files")
    check("--dump exits 0", dumped.returncode == 0, dumped.stderr.decode())
    saves = [line for line in map(json.loads, dumped.stdout.decode().splitlines())
             if line.get("type") == "SAVE_STATIC_MOUNT" and line.get("name") == "team"]
    check("the revoked mount is dumped with enabled false", len(saves) == 1 and saves[0].get("enabled") is False,
          f"got {saves}")
    restored = jar_client("--restore", stdin=dumped.stdout)
    check("--restore exits 0", restored.returncode == 0, restored.stderr.decode())
    stored = admin.mount("team", TEAM)
    check("the restored mount is disabled, by its saver rather than a revocation",
          stored.get("enabled") is False and stored.get("disabledReason") is None
          and stored.get("definer") == ADMIN_USERNAME, f"got {stored}")
    check("and still answers 404", request("GET", f"/{TEAM}/team/").status == 404, "")


def test_delete_stops_serving(conn: Conn):
    section("DELETE_STATIC_MOUNT stops serving")
    check_status("delete the raw mount", conn.delete_mount("raw"), "OK")
    reply = request("GET", f"{BASE}/raw/app.js")
    check("its path falls through to the site's fallback", reply.status == 200 and reply.body == INDEX,
          f"got {reply.status} {reply.body[:40]!r}")
    check_status("delete the site mount", conn.delete_mount("site"), "OK")
    check_status("deleting it again is OK", conn.delete_mount("site"), "OK")
    for path in (f"{BASE}/", f"{BASE}/app.js", f"{BASE}/products/42"):
        reply = request("GET", path)
        check(f"{path} is 404", reply.status == 404, f"got {reply.status}")
    names = [entry.get("name") for entry in conn.list_mounts().get("staticMounts") or []]
    check("only docs is left", names == ["docs"], f"got {names}")


def main():
    bu.banner("Static sites test suite")
    bu.require_jar()
    if bu.port_open() or HTTP.port_open():
        print(f"port {PORT} or {HTTP_PORT} is already in use", file=sys.stderr)
        sys.exit(1)
    work_dir = tempfile.mkdtemp(prefix="mpp-static-sites-test-")
    log_path = os.path.join(work_dir, "server.out")
    proc = None
    try:
        print(f"work dir: {work_dir}")
        write_config(work_dir)
        proc = bu.start_server(work_dir, log_path)
        with admin_conn() as conn:
            setup_data(conn)
            test_mount_operations(conn)
            test_serving_the_site(conn)
            test_folders()
            test_longest_prefix_wins()
            test_conditional_requests(conn)
            test_ranges()
            test_large_file()
            test_head()
            test_precompressed(conn)
            test_file_middleware_keeps_file_semantics(conn)
            test_entrypoint_wins(conn)
            test_binary_entrypoint_bodies(conn)
            test_definer_losing_read(conn)
            test_a_restored_revoked_mount_stays_disabled(conn)

        proc = restart(proc, work_dir, log_path, httpHostProjects=f"{SITE_HOST}={PROJECT},{TEAM_HOST}={TEAM}")
        test_host_mapping()
        with admin_conn() as conn:
            test_delete_stops_serving(conn)
    except Exception as exc:  # noqa: BLE001
        print(f"\nunexpected failure: {exc}", file=sys.stderr)
        bu.dump_log(log_path)
        bu.record_failure()
    finally:
        bu.stop_server(proc)

    bu.summary(on_failure=lambda: bu.dump_log(log_path))


if __name__ == "__main__":
    main()
