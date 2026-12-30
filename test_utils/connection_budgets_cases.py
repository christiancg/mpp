import os
import tempfile
import time

import base_utils as bu
from base_utils import Conn, check, check_code, check_status, section

DRIP_CHUNK_BYTES = 16 * 1024
TRANSACTION_POOL = "200kb"
TRANSACTION_DOC_CHARS = 60_000
TRANSACTION_DOCS_PER_HOLDER = 3


def test_a_drip_reader_is_closed_and_frees_the_response_budget(log_path: str, aggregate: dict, stall_timeout_s: float,
                                                               stall_log: str):
    section("A client reading 16 KiB per half stall timeout is closed like a non-reader, freeing its unsent bytes")
    stalls_before = bu.read_log(log_path).count(stall_log)
    drip = bu.non_reading_conn()
    try:
        check("The large AGGREGATE is sent", bu.send_without_reading(drip, aggregate))
        deadline = time.time() + 2 * stall_timeout_s + 15
        while time.time() < deadline and bu.read_log(log_path).count(stall_log) == stalls_before:
            time.sleep(stall_timeout_s / 2)
            drip.s.recv(DRIP_CHUNK_BYTES)
        check("The server closes the drip reader for moving too few bytes",
              bu.read_log(log_path).count(stall_log) > stalls_before, "no stall line within twice the stall timeout")
        check("Its connection then ends", bu.read_until_closed(drip, timeout=30.0), "the connection stayed open")
    finally:
        drip.close()
    with Conn.authenticated() as reader:
        check_status("A large read is answered once the drip reader is gone", reader.send(aggregate, timeout=60),
                     "OK")


def transactional_save(conn: Conn, project: str, coll: str, doc_id: str) -> dict:
    return conn.send({"type": "SAVE", "project": project, "collection": coll,
                      "document": {"_id": doc_id, "blob": "t" * TRANSACTION_DOC_CHARS}})


def holder_with_buffered_documents(project: str, coll: str, prefix: str) -> Conn:
    holder = Conn.authenticated()
    check_status(f"START_TRANSACTION for {prefix}", holder.send({"type": "START_TRANSACTION"}), "OK")
    for i in range(TRANSACTION_DOCS_PER_HOLDER):
        check_status(f"{prefix} buffers document {i}", transactional_save(holder, project, coll, f"{prefix}-{i}"), "OK")
    return holder


def test_buffered_transactions_share_one_budget(project: str, coll: str):
    section(f"Open transactions share transactionTotalMaxBytes={TRANSACTION_POOL}")
    other = f"{coll}_second"
    with Conn.authenticated() as admin:
        check_status("CREATE_COLLECTION for the second holder",
                     admin.send({"type": "CREATE_COLLECTION", "project": project, "collection": other}), "OK")
    first = holder_with_buffered_documents(project, coll, "pool-first")
    second = Conn.authenticated()
    try:
        check_status("START_TRANSACTION for the second holder", second.send({"type": "START_TRANSACTION"}), "OK")
        check_code("Its SAVE past the shared budget -> 503-21",
                   transactional_save(second, project, other, "pool-second"),
                   "ERROR", "503-21")
        check_status("The first holder commits what it buffered", first.send({"type": "COMMIT_TRANSACTION"}), "OK")
        check_status("The second holder's retry buffers once the first ended",
                     transactional_save(second, project, other, "pool-second"), "OK")
        check_status("The second holder commits", second.send({"type": "COMMIT_TRANSACTION"}), "OK")
        check_status("The retried document is durable", second.send(
            {"type": "FIND_BY_ID", "project": project, "collection": other, "_id": "pool-second"}), "OK")
    finally:
        first.close()
        second.close()
    departing = holder_with_buffered_documents(project, coll, "pool-departing")
    departing.close()
    time.sleep(1.0)
    after = holder_with_buffered_documents(project, coll, "pool-after")
    try:
        check_status("A disconnect gave its bytes back, so a new holder buffers as much",
                     after.send({"type": "ROLLBACK_TRANSACTION"}), "OK")
    finally:
        after.close()


def test_derived_limits_are_written_auto_and_refuse_zero(port: int) -> str:
    section("maxUnsentResponseBytes and maxConcurrentPasswordChecks take auto and refuse 0; cacheMaxBytes takes auto")
    work_dir = tempfile.mkdtemp(prefix="mpp-connlimits-auto-")
    log_path = os.path.join(work_dir, "server.log")
    bu.write_config(work_dir, port, cacheMaxBytes="auto", maxUnsentResponseBytes="auto",
                    maxConcurrentPasswordChecks="auto")
    proc = bu.start_server(work_dir, log_path, port=port)
    try:
        with Conn.authenticated() as conn:
            check_status("a server with every derived limit set to auto starts and serves",
                         conn.send({"type": "LIST_PROJECTS"}), "OK")
    finally:
        bu.stop_server(proc, port=port, wait_for_port=True)
    for key in ("maxUnsentResponseBytes", "maxConcurrentPasswordChecks"):
        refused_dir = tempfile.mkdtemp(prefix="mpp-connlimits-zero-")
        refused_log = os.path.join(refused_dir, "server.log")
        bu.write_config(refused_dir, port, **{key: 0})
        code = bu.run_until_exit(refused_dir, refused_log)
        fatal = [line for line in bu.read_log(refused_log).splitlines() if "FATAL" in line]
        check(f"{key}=0 stops the server from starting", code is not None and code != 0, f"exit={code}")
        check(f"and a FATAL line names {key}", any(key in line for line in fatal), f"fatal={fatal}")
    return log_path
