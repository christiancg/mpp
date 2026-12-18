import threading

import base_utils as bu
from base_utils import check, check_code, check_result, section

XMX = "256m"
WORKERS = 4
ROUNDS = 10
CEILING_MESSAGE = "the server heap is above its scripting ceiling"
SCRYPT = 'import crypto from "crypto";\n' \
         'return crypto.scryptSync("a password", "a salt", 32, { N: 16384, r: 8, p: 5 }).length;'
KEEP_FILLING = 'const kept = [];\n' \
               'for (let i = 0; i < 64; i++) { kept.push("x".repeat(4000000) + i); }\n' \
               'return kept.length;'


def run(conn: bu.Conn, project: str, script: str) -> dict:
    return conn.send({"type": "RUN_SCRIPT", "projectName": project, "script": script})


def test_freed_garbage_does_not_trip_the_heap_ceiling(project: str, connect):
    section(f"{WORKERS * ROUNDS} concurrent scrypt runs under -Xmx{XMX} are not refused for the garbage they leave")
    failures = []

    def worker():
        with connect() as conn:
            for _ in range(ROUNDS):
                reply = run(conn, project, SCRYPT)
                if reply.get("status") != "OK" or reply.get("result") != 32:
                    failures.append(reply)

    threads = [threading.Thread(target=worker) for _ in range(WORKERS)]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    check("every scrypt run answers its 32-byte key", not failures, f"{len(failures)} failed, first: {failures[:1]}")


def test_a_heap_kept_full_still_stops_the_script(conn: bu.Conn, project: str):
    section(f"a script that keeps filling a -Xmx{XMX} heap is stopped by the ceiling, not by the JVM")
    reply = run(conn, project, KEEP_FILLING)
    check_code("the script is stopped with a memory error", reply, "ERROR", "400-12")
    check("the message names the heap ceiling", CEILING_MESSAGE in (reply.get("message") or ""),
          f"msg={reply.get('message')!r}")
    check_result("the server still runs scripts afterwards", run(conn, project, "return 1 + 1;"), 2)
