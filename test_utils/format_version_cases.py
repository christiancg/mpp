import hashlib
import json
import os
import tempfile

import base_utils as bu
from base_utils import Conn, check, check_status, section

PROJECT = "format_project"
COLL = "docs"
DOC = {"_id": "kept", "body": "written before the refusals"}


def _stamp_path(work_dir: str) -> str:
    return os.path.join(work_dir, "db", "format.json")


def _read_stamp(work_dir: str) -> dict:
    with open(_stamp_path(work_dir), "rb") as fp:
        return json.loads(fp.read())


def _write_stamp(work_dir: str, content: bytes):
    with open(_stamp_path(work_dir), "wb") as fp:
        fp.write(content)


def _folder_digest(work_dir: str) -> dict:
    digest = {}
    root = os.path.join(work_dir, "db")
    for folder, _, files in os.walk(root):
        for name in files:
            path = os.path.join(folder, name)
            with open(path, "rb") as fp:
                digest[os.path.relpath(path, root)] = hashlib.sha256(fp.read()).hexdigest()
    return digest


def _refused(label: str, work_dir: str, port: int, expected: list):
    log_path = os.path.join(work_dir, f"refused-{label.replace(' ', '-')}.out")
    before = _folder_digest(work_dir)
    code = bu.run_until_exit(work_dir, log_path)
    log = bu.read_log(log_path)
    fatal = next((line for line in log.splitlines() if "FATAL" in line), log[-600:])
    check(f"{label}: the server exits non-zero", code is not None and code != 0, f"exit={code}")
    check(f"{label}: a FATAL line says why", "FATAL" in log and "will not start" in log
          and all(text in fatal for text in expected), fatal)
    check(f"{label}: no port was opened", not bu.port_open(port=port))
    check(f"{label}: every file of the directory is left as it was", _folder_digest(work_dir) == before)


def test_a_fresh_folder_is_stamped(work_dir: str, port: int) -> bytes:
    section("A fresh directory is stamped with the storage format")
    proc = bu.start_server(work_dir, os.path.join(work_dir, "server.out"), port=port)
    try:
        with Conn.authenticated(port=port) as c:
            check_status("create the project", c.send({"type": "CREATE_PROJECT", "project": PROJECT}), "OK")
            check_status("create the collection", c.send({"type": "CREATE_COLLECTION", "project": PROJECT,
                                                          "collection": COLL}), "OK")
            check_status("save a document", c.send({"type": "SAVE", "project": PROJECT, "collection": COLL,
                                                    "object": DOC}), "OK")
            info = c.send({"type": "SERVER_INFO"}).get("server") or {}
    finally:
        bu.stop_server(proc, port=port)
    check("db/format.json exists", os.path.isfile(_stamp_path(work_dir)))
    stamp = _read_stamp(work_dir)
    check("its formatVersion is SERVER_INFO's storageFormatVersion",
          isinstance(stamp.get("formatVersion"), int) and stamp["formatVersion"] == info.get("storageFormatVersion"),
          f"stamp={stamp}, server={info}")
    check("it names the release that wrote it", stamp.get("writtenBy") == info.get("version"),
          f"stamp={stamp}, server={info}")
    check("SERVER_INFO speaks protocol 2 and storage format 3",
          info.get("protocolVersion") == 2 and info.get("storageFormatVersion") == 3, f"server={info}")
    check("the admin metadata keeps its projects in admin/projects",
          os.path.isdir(os.path.join(work_dir, "db", "admin", "projects"))
          and not os.path.exists(os.path.join(work_dir, "db", "admin", "databases")))
    with open(_stamp_path(work_dir), "rb") as fp:
        return fp.read()


def test_a_newer_format_refuses_to_start(work_dir: str, port: int, original: dict):
    section("A directory stamped by a newer storage format refuses to start")
    newer = {"formatVersion": original["formatVersion"] + 1, "writtenBy": "9.9.9"}
    _write_stamp(work_dir, json.dumps(newer).encode())
    _refused("newer format", work_dir, port, ["storage format", "9.9.9", "format.json"])


def test_an_invalid_format_version_refuses_to_start(work_dir: str, port: int):
    section("A stamp whose formatVersion is not a positive whole number refuses to start")
    _write_stamp(work_dir, b'{"formatVersion":0,"writtenBy":"0.0.1"}')
    _refused("format version 0", work_dir, port, ["format.json", "must be a positive whole number"])


def test_a_malformed_stamp_refuses_to_start(work_dir: str, port: int):
    section("A malformed stamp refuses to start instead of being read as a fresh directory")
    _write_stamp(work_dir, b"not json")
    _refused("malformed stamp", work_dir, port, ["format.json", "not a valid storage format stamp"])


def test_an_older_format_refuses_to_start(work_dir: str, port: int, original: dict):
    section("A directory stamped by an older storage format refuses to start")
    older = {"formatVersion": original["formatVersion"] - 1, "writtenBy": "0.1.0"}
    _write_stamp(work_dir, json.dumps(older).encode())
    _refused("older format", work_dir, port, [f"storage format {older['formatVersion']}", "0.1.0", "--dump"])


def test_an_unstamped_folder_refuses_to_start(work_dir: str, port: int):
    section("A directory holding data but no stamp is read as format 1 and refuses to start")
    os.remove(_stamp_path(work_dir))
    _refused("unstamped directory", work_dir, port, ["storage format 1", "format.json"])
    check("unstamped directory: no stamp was written", not os.path.exists(_stamp_path(work_dir)))


def test_the_original_stamp_starts_and_serves_the_data(work_dir: str, port: int, original: bytes):
    section("With the original stamp back, the server starts and serves what it held")
    _write_stamp(work_dir, original)
    proc = bu.start_server(work_dir, os.path.join(work_dir, "server.out"), port=port)
    try:
        with Conn.authenticated(port=port) as c:
            found = c.send({"type": "FIND_BY_ID", "project": PROJECT, "collection": COLL, "_id": DOC["_id"]})
    finally:
        bu.stop_server(proc, port=port)
    check("the document written before the refusals is there", (found.get("object") or {}).get("body") == DOC["body"],
          json.dumps(found))
    with open(_stamp_path(work_dir), "rb") as fp:
        check("a matching stamp is never rewritten", fp.read() == original)


def run_all(write_config, port: int):
    work_dir = tempfile.mkdtemp(prefix="mpp-client-format-")
    write_config(work_dir, port)
    original = test_a_fresh_folder_is_stamped(work_dir, port)
    test_a_newer_format_refuses_to_start(work_dir, port, json.loads(original))
    test_an_invalid_format_version_refuses_to_start(work_dir, port)
    test_a_malformed_stamp_refuses_to_start(work_dir, port)
    test_an_older_format_refuses_to_start(work_dir, port, json.loads(original))
    test_an_unstamped_folder_refuses_to_start(work_dir, port)
    test_the_original_stamp_starts_and_serves_the_data(work_dir, port, original)
