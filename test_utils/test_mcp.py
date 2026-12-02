import os
import sys
import tempfile

import base_utils as bu
import client_mcp_cases as mcp_cases

HOST = "127.0.0.1"
PORT = int(os.environ.get("MCP_TEST_PORT", "9466"))
HTTP_PORT = int(os.environ.get("MCP_TEST_HTTP_PORT", "9467"))

bu.configure(host=HOST, port=PORT)


def main():
    bu.banner("MCP server (--mcp) test suite", HOST, PORT)
    bu.require_jar()
    for port in (PORT, HTTP_PORT):
        if bu.port_open(HOST, port):
            print(f"port {port} is already in use", file=sys.stderr)
            sys.exit(1)
    work_dir = tempfile.mkdtemp(prefix="mpp-mcp-server-")
    log_path = os.path.join(work_dir, "server.out")
    server = None
    try:
        bu.write_config(work_dir, PORT, scriptsEnabled=True, httpPort=HTTP_PORT)
        server = bu.start_server(work_dir, log_path, port=PORT)
        mcp_cases.test_mcp(PORT, HTTP_PORT)
    except Exception as exc:  # noqa: BLE001
        print(f"\nunexpected failure: {exc}", file=sys.stderr)
        bu.dump_log(log_path)
        bu.record_failure()
    finally:
        bu.stop_server(server, port=PORT)

    bu.summary(on_failure=lambda: bu.dump_log(log_path))


if __name__ == "__main__":
    main()
