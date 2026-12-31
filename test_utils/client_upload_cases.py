import base64
import hashlib
import json
import os
import shutil
import tempfile

from base_utils import Conn, check, check_status, section

PROJECT = "client_files"
SITE = "/site"
BIG_SIZE = 9 * 1024 * 1024 + 123
READ_WINDOW = 4 * 1024 * 1024


def _tree() -> dict:
    big = os.urandom(BIG_SIZE)
    return {
        "index.html": b"<h1>files</h1>",
        "css/app.css": b"body { color: red }",
        "media/video/big.bin": big,
        "empty.txt": b"",
        ".well-known/security.txt": b"Contact: nobody",
    }


def _write_tree(root: str, files: dict, empty_directories=("drafts/later",)):
    for relative, content in files.items():
        path = os.path.join(root, *relative.split("/"))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as fp:
            fp.write(content)
    for directory in empty_directories:
        os.makedirs(os.path.join(root, *directory.split("/")), exist_ok=True)


def _read_local(root: str) -> dict:
    found = {}
    for directory, _, names in os.walk(root):
        for name in names:
            path = os.path.join(directory, name)
            with open(path, "rb") as fp:
                found[os.path.relpath(path, root).replace(os.sep, "/")] = fp.read()
    return found


def read_remote(conn: Conn, project: str, path: str):
    content, offset = b"", 0
    while True:
        reply = conn.send({"type": "READ_FILE", "project": project, "path": path, "offset": offset,
                           "length": READ_WINDOW})
        if reply.get("status") != "OK":
            return None
        window = base64.b64decode(reply.get("content") or "")
        content += window
        offset += len(window)
        if reply.get("eof") or not window:
            return content


def listing(conn: Conn, project: str, path: str) -> dict:
    reply = conn.send({"type": "LIST_FILES", "project": project, "path": path, "recursive": True})
    return {entry["path"]: entry["kind"] for entry in reply.get("entries") or []}


def _digest(content) -> str:
    return "missing" if content is None else hashlib.sha256(content).hexdigest()[:16]


def test_upload_and_download(cwd: str, client, port: int):
    section("--upload and --download mirror a local directory")
    files = _tree()
    local = tempfile.mkdtemp(prefix="mpp-upload-")
    downloaded = tempfile.mkdtemp(prefix="mpp-download-")
    try:
        _write_tree(local, files)
        with Conn.authenticated(port=port) as conn:
            check_status(f"create {PROJECT}", conn.send({"type": "CREATE_PROJECT", "project": PROJECT}), "OK")
            uploaded = client(cwd, "--upload", local, "--project", PROJECT, "--to", SITE)
            check("--upload exits 0", uploaded.returncode == 0, uploaded.stderr.decode())
            check("and prints one summary line", f"uploaded {len(files)} files" in uploaded.stderr.decode(),
                  uploaded.stderr.decode())
            remote = listing(conn, PROJECT, SITE)
            check("every file and directory is there, the empty one too",
                  all(f"{SITE}/{relative}" in remote for relative in files)
                  and remote.get(f"{SITE}/drafts/later") == "DIRECTORY", json.dumps(remote)[:400])
            check("no staging sibling is left behind", not any(".upload-" in path for path in remote), str(remote))
            remote_big = read_remote(conn, PROJECT, f"{SITE}/media/video/big.bin")
            check("the 9 MiB file arrived byte for byte",
                  _digest(remote_big) == _digest(files["media/video/big.bin"]), _digest(remote_big))
            check_status("add a remote file the directory doesn't have", conn.send({
                "type": "WRITE_FILE", "project": PROJECT, "path": f"{SITE}/stale/old.txt", "content": "old",
                "encoding": "utf8"}), "OK")
            kept = client(cwd, "--upload", local, "--project", PROJECT, "--to", SITE)
            check("a plain --upload leaves extra remote files alone", kept.returncode == 0
                  and f"{SITE}/stale/old.txt" in listing(conn, PROJECT, SITE), kept.stderr.decode())
            pruned = client(cwd, "--upload", local, "--project", PROJECT, "--to", SITE, "--delete-extra")
            check("--delete-extra removes them", pruned.returncode == 0 and ", deleted 2" in pruned.stderr.decode()
                  and f"{SITE}/stale" not in listing(conn, PROJECT, SITE), pruned.stderr.decode())

            fetched = client(cwd, "--download", SITE, "--project", PROJECT, "--to", downloaded)
            check("--download exits 0", fetched.returncode == 0, fetched.stderr.decode())
            check("into an empty directory, bytes equal", _read_local(downloaded) == files,
                  str(sorted(_read_local(downloaded))))
            check("with the empty directory too", os.path.isdir(os.path.join(downloaded, "drafts", "later")), "")
            again = client(cwd, "--download", SITE, "--project", PROJECT, "--to", downloaded)
            check("a second --download refuses to overwrite", again.returncode == 1
                  and "pass --overwrite" in again.stderr.decode(), again.stderr.decode())
            forced = client(cwd, "--download", SITE, "--project", PROJECT, "--to", downloaded, "--overwrite")
            check("--overwrite replaces them", forced.returncode == 0, forced.stderr.decode())

            nested = "/releases/2026/12"
            deep = client(cwd, "--upload", local, "--project", PROJECT, "--to", nested)
            check("--upload creates the missing parents of its target", deep.returncode == 0
                  and f"{nested}/drafts/later" in listing(conn, PROJECT, nested), deep.stderr.decode())

            with open(os.path.join(local, "bad%name.txt"), "wb") as fp:
                fp.write(b"x")
            before = listing(conn, PROJECT, SITE)
            refused = client(cwd, "--upload", local, "--project", PROJECT, "--to", SITE)
            check("a name the path grammar refuses aborts the upload", refused.returncode == 1
                  and "nothing was uploaded" in refused.stderr.decode(), refused.stderr.decode())
            check("before anything is sent", listing(conn, PROJECT, SITE) == before, "")
    finally:
        shutil.rmtree(local, ignore_errors=True)
        shutil.rmtree(downloaded, ignore_errors=True)
