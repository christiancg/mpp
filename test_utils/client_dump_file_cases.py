import json

from base_utils import Conn, check, check_status, section
from client_upload_cases import PROJECT, SITE, listing, read_remote


def test_files_ride_the_dump(cwd: str, client, source_port: int, target_port: int):
    section("--dump carries the project files and --restore puts them back")
    dumped = client(cwd, "--dump", "--projects", PROJECT)
    check("the dump exits 0", dumped.returncode == 0, dumped.stderr.decode())
    types = [json.loads(line).get("type") for line in dumped.stdout.decode().splitlines()]
    check("it holds file writes after the definitions", "MOVE_FILE" in types
          and types.index("MAKE_DIRECTORY") > types.index("CREATE_PROJECT"), str(sorted(set(types))))
    restored = client(cwd, "--restore", port=target_port, stdin=dumped.stdout)
    check("the restore exits 0", restored.returncode == 0, restored.stderr.decode())
    with Conn.authenticated(port=source_port) as source, Conn.authenticated(port=target_port) as target:
        source_listing = listing(source, PROJECT, "/")
        target_listing = listing(target, PROJECT, "/")
        check("the target has the same tree", source_listing == target_listing,
              f"source {len(source_listing)}, target {len(target_listing)}")
        files = [path for path, kind in source_listing.items() if kind == "FILE"]
        check("and every file reads back the same bytes",
              all(read_remote(source, PROJECT, path) == read_remote(target, PROJECT, path) for path in files),
              f"{len(files)} files")
        check_status("change a file on the target", target.send({
            "type": "WRITE_FILE", "projectName": PROJECT, "path": f"{SITE}/index.html", "content": "changed",
            "encoding": "utf8"}), "OK")
        again = client(cwd, "--restore", port=target_port, stdin=dumped.stdout)
        check("restoring into the live project replaces it", again.returncode == 0
              and read_remote(target, PROJECT, f"{SITE}/index.html") == b"<h1>files</h1>", again.stderr.decode())
    without = client(cwd, "--dump", "--projects", PROJECT, "--no-files")
    check("--no-files leaves them out", without.returncode == 0
          and b"WRITE_FILE" not in without.stdout and b"MAKE_DIRECTORY" not in without.stdout,
          without.stderr.decode())
