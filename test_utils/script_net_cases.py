import os
import socket
import socketserver
import ssl
import subprocess
import threading
import time

import base_utils as bu
from base_utils import check, check_result, check_status, section

NET_COLL = "net_events"
MAX_SOCKETS = 2
MAX_BYTES = "64Kb"
READ_TIMEOUT_MS = 500


class NetFixture:
    def __init__(self, work_dir: str):
        self.cert, self.key = self_signed_certificate(work_dir)
        with open(self.cert) as pem:
            self.ca = pem.read()
        self.client_cert, self.client_key = client_certificate(work_dir)
        with open(self.client_cert) as pem:
            self.client_cert_pem = pem.read()
        with open(self.client_key) as pem:
            self.client_key_pem = pem.read()
        self.received = []
        self.ended = threading.Event()
        self._servers = []
        self.echo_port = self._serve(self._echo)
        self.greeting_port = self._serve(self._greet_and_close)
        self.starttls_port = self._serve(self._starttls_echo)
        self.mutual_port = self._serve(self._mutual_tls_echo)

    def allowlist(self) -> str:
        return ",".join(f"127.0.0.1:{port}"
                        for port in (self.echo_port, self.greeting_port, self.starttls_port, self.mutual_port))

    def stop(self):
        for server in self._servers:
            server.shutdown()
            server.server_close()

    def _serve(self, handle) -> int:
        fixture = self

        class Handler(socketserver.BaseRequestHandler):
            def handle(self):
                try:
                    handle(self.request)
                except (OSError, ssl.SSLError):
                    pass
                finally:
                    fixture.ended.set()

        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), Handler)
        server.daemon_threads = True
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self._servers.append(server)
        return int(server.server_address[1])

    def _pump(self, conn):
        while True:
            data = conn.recv(4096)
            if not data:
                return
            self.received.append(data)
            conn.sendall(data)

    def _echo(self, conn):
        self._pump(conn)

    @staticmethod
    def _greet_and_close(conn):
        conn.sendall(b"bye")

    def _starttls_echo(self, conn):
        line = b""
        while not line.endswith(b"\r\n"):
            chunk = conn.recv(1)
            if not chunk:
                return
            line += chunk
        if line != b"STARTTLS\r\n":
            conn.sendall(b"NO\r\n")
            return
        conn.sendall(b"OK\r\n")
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(self.cert, self.key)
        with context.wrap_socket(conn, server_side=True) as secured:
            self._pump(secured)


    def _mutual_tls_echo(self, conn):
        with mutual_tls_context(self.cert, self.key, self.client_cert).wrap_socket(conn, server_side=True) as secured:
            self._pump(secured)


def mutual_tls_context(cert: str, key: str, client_cert: str) -> ssl.SSLContext:
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(cert, key)
    context.verify_mode = ssl.CERT_REQUIRED
    context.load_verify_locations(client_cert)
    return context


def client_certificate(work_dir: str):
    cert = os.path.join(work_dir, "net-client-cert.pem")
    key = os.path.join(work_dir, "net-client-key.pem")
    subprocess.run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-out", key], check=True,
                   capture_output=True)
    subprocess.run(["openssl", "req", "-x509", "-new", "-key", key, "-days", "2", "-subj", "/CN=mpp-script-client",
                    "-out", cert], check=True, capture_output=True)
    return cert, key


def self_signed_certificate(work_dir: str):
    cert = os.path.join(work_dir, "net-fixture-cert.pem")
    key = os.path.join(work_dir, "net-fixture-key.pem")
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2", "-subj",
                    "/CN=localhost", "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1",
                    "-keyout", key, "-out", cert], check=True, capture_output=True)
    return cert, key


def settings(fixture: NetFixture) -> dict:
    return {"scriptNetEnabled": True, "scriptNetAllowlist": fixture.allowlist(), "scriptNetMaxSockets": MAX_SOCKETS,
            "scriptNetMaxBytes": MAX_BYTES, "scriptNetReadTimeoutMs": READ_TIMEOUT_MS, "triggersEnabled": True}


def run(conn: bu.Conn, project: str, script: str, args=None) -> dict:
    payload = {"type": "RUN_SCRIPT", "projectName": project, "script": script}
    if args is not None:
        payload["args"] = args
    return conn.send(payload)


def check_rejected(label: str, response: dict, message: str):
    check(label, response.get("status") == "ERROR" and response.get("errorCode") == "400-9"
          and message in (response.get("message") or ""),
          f"expected 400-9 containing {message!r}, got {response.get('errorCode')} {response.get('message')!r}")


ECHO = """
import net from "net";
import args from "args";
const conn = await net.connect({ host: "127.0.0.1", port: args.port });
await conn.write("hi ");
await conn.write(Buffer.from([0x6f, 0x6b]));
const buf = Buffer.alloc(5);
let got = 0;
while (got < 5) {
    got += await conn.read(buf.subarray(got));
}
conn.close();
return buf.toString() + "|" + conn.tls;
"""


def test_net_echo_round_trip(conn: bu.Conn, project: str, fixture: NetFixture):
    section("net: an echo round trip from RUN_SCRIPT")
    check_result("bytes and a string go out and come back", run(conn, project, ECHO, {"port": fixture.echo_port}),
                 "hi ok|false")
    check_result("the end of the stream reads null", run(conn, project, """
        import net from "net";
        import args from "args";
        const conn = await net.connect({ host: "127.0.0.1", port: args.port });
        const buf = Buffer.alloc(8);
        const n = await conn.read(buf);
        return buf.subarray(0, n).toString() + ":" + await conn.read(buf);
        """, {"port": fixture.greeting_port}), "bye:null")


def test_net_from_a_procedure_and_a_trigger(conn: bu.Conn, project: str, fixture: NetFixture):
    section("net: a library procedure used by CALL_PROCEDURE and by an after trigger")
    check_status("save the netlib library", conn.send({
        "type": "SAVE_PROCEDURE", "projectName": project, "name": "netlib", "script": f"""
            import net from "net";
            export async function send(text) {{
                const conn = await net.connect({{ host: "127.0.0.1", port: {fixture.echo_port} }});
                await conn.write(text);
                const buf = Buffer.alloc(Buffer.byteLength(text));
                let got = 0;
                while (got < buf.length) {{
                    got += await conn.read(buf.subarray(got));
                }}
                conn.close();
                return buf.toString();
            }}
            export function available() {{
                return typeof net.connect;
            }}
            """}), "OK")
    check_status("save a caller", conn.send({
        "type": "SAVE_PROCEDURE", "projectName": project, "name": "net_caller",
        "script": 'import { send } from "procedures/netlib";\nreturn await send("from a procedure");'}), "OK")
    called = conn.send({"type": "CALL_PROCEDURE", "projectName": project, "procedureName": "net_caller"})
    check("CALL_PROCEDURE reaches the echo server", called.get("result") == "from a procedure", f"got {called}")

    check_status("create the trigger collection",
                 conn.send({"type": "CREATE_COLLECTION", "projectName": project, "collectionName": NET_COLL}), "OK")
    check_status("save the trigger procedure", conn.send({
        "type": "SAVE_PROCEDURE", "projectName": project, "name": "net_notify",
        "script": 'import args from "args";\nimport { send } from "procedures/netlib";\n'
                  'await send("saved:" + args.id);'}), "OK")
    check_status("install the after trigger", conn.send({
        "type": "SAVE_TRIGGER", "projectName": project, "collectionName": NET_COLL, "name": "net_after",
        "events": ["CREATED"], "procedureName": "net_notify"}), "OK")
    fixture.received.clear()
    check_status("save a document", conn.send({"type": "SAVE", "projectName": project, "collectionName": NET_COLL,
                                               "object": {"_id": "n1"}}), "OK")
    reached = bu.wait_until(lambda: b"saved:n1" in b"".join(fixture.received), 10)
    check("the after trigger wrote the id to the echo server", bool(reached), f"received={fixture.received!r}")
    conn.send({"type": "DELETE_TRIGGER", "projectName": project, "collectionName": NET_COLL, "name": "net_after"})


def test_net_refused_in_a_before_trigger(conn: bu.Conn, project: str, fixture: NetFixture):
    section("net: a before trigger loads the library but cannot connect")
    check_status("save the before trigger procedure", conn.send({
        "type": "SAVE_PROCEDURE", "projectName": project, "name": "net_trigger",
        "script": 'import { available, send } from "procedures/netlib";\n'
                  'export default (doc) => { send("from a before trigger").catch(() => null);'
                  ' return { ...doc, netImport: available() }; };'}), "OK")
    check_status("install the before trigger", conn.send({
        "type": "SAVE_TRIGGER", "projectName": project, "collectionName": NET_COLL, "name": "net_before",
        "events": ["CREATED"], "procedureName": "net_trigger", "timing": "before"}), "OK")
    fixture.received.clear()
    check_status("the write goes through", conn.send({"type": "SAVE", "projectName": project,
                                                      "collectionName": NET_COLL, "object": {"_id": "h1"}}), "OK")
    stored = conn.send({"type": "FIND_BY_ID", "projectName": project, "collectionName": NET_COLL, "_id": "h1"})
    check("the trigger imported net", (stored.get("object") or {}).get("netImport") == "function", f"got {stored}")
    time.sleep(0.5)
    check("… and nothing reached the echo server", b"from a before trigger" not in b"".join(fixture.received),
          f"received={fixture.received!r}")
    conn.send({"type": "DELETE_TRIGGER", "projectName": project, "collectionName": NET_COLL, "name": "net_before"})


STARTTLS = """
import net from "net";
import args from "args";
const conn = await net.connect({ host: "127.0.0.1", port: args.port });
await conn.write("STARTTLS\\r\\n");
const ok = Buffer.alloc(4);
let got = 0;
while (got < 4) {
    got += await conn.read(ok.subarray(got));
}
await conn.startTls(args.ca === undefined ? {} : { serverName: "localhost", ca: args.ca });
await conn.write("secret");
const buf = Buffer.alloc(6);
got = 0;
while (got < 6) {
    got += await conn.read(buf.subarray(got));
}
conn.close();
return ok.toString().trim() + "|" + buf.toString() + "|" + conn.tls;
"""


def test_net_starttls(conn: bu.Conn, project: str, fixture: NetFixture):
    section("net: STARTTLS upgrades a live connection")
    check_result("a plaintext greeting, then TLS with the fixture's CA", run(
        conn, project, STARTTLS, {"port": fixture.starttls_port, "ca": fixture.ca}), "OK|secret|true")
    check_rejected("an untrusted certificate fails the handshake",
                   run(conn, project, STARTTLS, {"port": fixture.starttls_port}), "net: tls handshake failed")


MUTUAL = """
import net from "net";
import args from "args";
const options = { host: "127.0.0.1", port: args.port, tls: true, serverName: "localhost", ca: args.ca };
const conn = await net.connect(args.cert === undefined ? options : { ...options, cert: args.cert, key: args.key });
await conn.write("mutual");
const buf = Buffer.alloc(6);
let got = 0;
while (got < 6) {
    const read = await conn.read(buf.subarray(got));
    if (read === null) {
        throw new Error("closed by the server");
    }
    got += read;
}
conn.close();
return buf.toString() + "|" + conn.tls;
"""


def test_net_client_certificate(conn: bu.Conn, project: str, fixture: NetFixture):
    section("net: a client certificate for a server that requires one")
    check_result("an EC client certificate (SEC1 key) satisfies the server", run(
        conn, project, MUTUAL, {"port": fixture.mutual_port, "ca": fixture.ca, "cert": fixture.client_cert_pem,
                                "key": fixture.client_key_pem}), "mutual|true")
    refused = run(conn, project, MUTUAL, {"port": fixture.mutual_port, "ca": fixture.ca})
    check("… and without one the server refuses",
          refused.get("status") == "ERROR" and refused.get("errorCode") == "400-9", f"got {refused}")
    check_rejected("cert without key is a TypeError", run(
        conn, project, MUTUAL, {"port": fixture.mutual_port, "ca": fixture.ca, "cert": fixture.client_cert_pem}),
        "net: cert and key must be given together")
    with open(fixture.key) as pem:
        server_key = pem.read()
    check_rejected("a key that does not belong to the certificate fails the handshake", run(
        conn, project, MUTUAL, {"port": fixture.mutual_port, "ca": fixture.ca, "cert": fixture.client_cert_pem,
                                "key": server_key}), "net: tls handshake failed")


def test_net_errors_are_opaque(conn: bu.Conn, project: str):
    section("net: failures report no connect detail")
    closed = socket.socket()
    closed.bind(("127.0.0.1", 0))
    closed_port = closed.getsockname()[1]
    closed.close()
    script = 'import net from "net";\nimport args from "args";\n' \
             'return await net.connect({ host: args.host, port: args.port }).catch(e => e.message);'
    check_result("an unlisted port of a listed host is not allowed",
                 run(conn, project, script, {"host": "127.0.0.1", "port": closed_port}), "net: host not allowed")
    check_result("an unlisted host is not allowed",
                 run(conn, project, script, {"host": "no-such-host.invalid", "port": 5432}), "net: host not allowed")
    caught = run(conn, project, """
        import net from "net";
        try {
            await net.connect({ host: "127.0.0.1", port: 70000 });
        } catch (e) {
            return e.name + ": " + e.message;
        }
        """)
    check_result("a bad port is a catchable TypeError", caught,
                 "TypeError: net.connect: port must be an integer from 1 to 65535")


def test_net_caps(conn: bu.Conn, project: str, fixture: NetFixture):
    section("net: the socket and byte caps")
    check_result(f"a third socket is over the cap of {MAX_SOCKETS}", run(conn, project, """
        import net from "net";
        import args from "args";
        const target = { host: "127.0.0.1", port: args.port };
        const open = [await net.connect(target), await net.connect(target)];
        const third = await net.connect(target).catch(e => e.message);
        open.forEach(s => s.close());
        return third;
        """, {"port": fixture.echo_port}), "net: too many sockets")
    check_result(f"a write past {MAX_BYTES} is refused", run(conn, project, """
        import net from "net";
        import args from "args";
        const conn = await net.connect({ host: "127.0.0.1", port: args.port });
        const refused = await conn.write(Buffer.alloc(65 * 1024)).catch(e => e.message);
        conn.close();
        return refused;
        """, {"port": fixture.echo_port}), "net: byte budget exceeded")
    started = time.time()
    check_result("a silent read times out and closes the socket", run(conn, project, """
        import net from "net";
        import args from "args";
        const conn = await net.connect({ host: "127.0.0.1", port: args.port });
        const timedOut = await conn.read(Buffer.alloc(1)).catch(e => e.message);
        const after = await conn.write("x").catch(e => e.message);
        return timedOut + "|" + after;
        """, {"port": fixture.echo_port}), "net: read timed out|net: connection closed")
    check("… after scriptNetReadTimeoutMs", time.time() - started < 3, f"took {time.time() - started:.2f}s")


def test_net_run_end_closes_sockets(conn: bu.Conn, project: str, fixture: NetFixture):
    section("net: the end of a run closes the sockets it left open")
    fixture.ended.clear()
    check_result("a script returns without closing", run(conn, project, """
        import net from "net";
        import args from "args";
        const conn = await net.connect({ host: "127.0.0.1", port: args.port });
        await conn.write("left open");
        return "returned";
        """, {"port": fixture.echo_port}), "returned")
    check("the echo server sees the connection end", fixture.ended.wait(5), "no end of stream within 5s")


def run_all(conn: bu.Conn, project: str, fixture: NetFixture):
    test_net_echo_round_trip(conn, project, fixture)
    test_net_from_a_procedure_and_a_trigger(conn, project, fixture)
    test_net_refused_in_a_before_trigger(conn, project, fixture)
    test_net_starttls(conn, project, fixture)
    test_net_client_certificate(conn, project, fixture)
    test_net_errors_are_opaque(conn, project)
    test_net_caps(conn, project, fixture)
    test_net_run_end_closes_sockets(conn, project, fixture)


def test_net_wildcard_refuses_loopback(conn: bu.Conn, project: str, fixture: NetFixture, log_path: str):
    section("net: under '*' only public hosts are reached")
    fixture.received.clear()
    for host, port in [("127.0.0.1", fixture.echo_port), ("localhost", fixture.echo_port), ("10.0.0.1", 5432),
                       ("169.254.169.254", 80), ("::1", fixture.echo_port), ("100.64.0.1", 6379)]:
        refused = run(conn, project, 'import net from "net";\nimport args from "args";\n'
                                     'return await net.connect({ host: args.host, port: args.port })'
                                     '.then(() => "connected", e => e.message);',
                      {"host": host, "port": port})
        check_result(f"{host}:{port} is refused", refused, "net: host not allowed")
    check("… and none of them reached the fixture", fixture.received == [], f"received={fixture.received!r}")
    with open(log_path, errors="replace") as log:
        check("the startup log warns about the wildcard",
              "scriptNetAllowlist lets any script open TCP connections" in log.read(), log_path)
