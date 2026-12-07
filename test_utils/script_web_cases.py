import base64
import email
import email.policy
import http.server
import json
import threading
import urllib.parse

import base_utils as bu
from base_utils import check, check_result, section


def run(conn: bu.Conn, project: str, script: str, args=None) -> dict:
    payload = {"type": "RUN_SCRIPT", "projectName": project, "script": script}
    if args is not None:
        payload["args"] = args
    return conn.send(payload)


def test_web_globals(conn: bu.Conn, project: str):
    section("Web APIs: text codecs, base64, URL, Blob, FormData and AES-GCM")
    check_result("TextEncoder and TextDecoder round-trip UTF-8 and stream a split character", run(conn, project, """
        const bytes = new TextEncoder().encode("é☕");
        const decoder = new TextDecoder();
        const head = decoder.decode(bytes.subarray(0, 3), { stream: true });
        return [bytes.join(), head + decoder.decode(bytes.subarray(3)), new TextDecoder("latin1").decode(new Uint8Array([0x80]))];
        """), ["195,169,226,152,149", "é☕", "€"])
    check_result("atob and btoa", run(conn, project, 'return [btoa("hello"), atob("aGVsbG8")];'), ["aGVsbG8=", "hello"])
    check_result("URL resolves, normalizes and keeps searchParams in step", run(conn, project, """
        const url = new URL("../b/./c?x=1#f", "https://User@Example.COM:443/a/z");
        url.searchParams.append("q", "a b");
        return [url.href, url.origin, url.hostname, url.searchParams.get("x"), URL.canParse("nope")];
        """), ["https://User@example.com/b/c?x=1&q=a+b#f", "https://example.com", "example.com", "1", False])
    check_result("an invalid URL is a TypeError", run(conn, project, """
        try { new URL("http://exa mple.com"); return "parsed"; } catch (e) { return e.name + ": " + e.message; }
        """), "TypeError: Invalid URL")
    check_result("Blob, File and FormData", run(conn, project, """
        const blob = new Blob(["ab", new Uint8Array([99])], { type: "text/plain" });
        const form = new FormData();
        form.append("file", blob, "abc.txt");
        form.append("note", "hi");
        return [await blob.text(), blob.size, form.get("file").name, form.get("file") instanceof File, [...form.keys()]];
        """), ["abc", 3, "abc.txt", True, ["file", "note"]])
    check_result("AES-128-GCM matches the NIST vector and AES-256-GCM round-trips with additional data",
                 run(conn, project, """
        const nist = crypto.encrypt("aes-128-gcm", new Uint8Array(16), new Uint8Array(16),
            { iv: new Uint8Array(12), encoding: "hex" });
        const key = crypto.getRandomValues(new Uint8Array(32));
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const sealed = crypto.encrypt("aes-256-gcm", key, "secret ☕", { iv, additionalData: "v1" });
        let forged = "accepted";
        try { crypto.decrypt("aes-256-gcm", key, sealed, { iv, additionalData: "v2" }); } catch (e) { forged = e.message; }
        return [nist, crypto.decrypt("aes-256-gcm", key, sealed, { iv, additionalData: "v1" }).toString(), forged];
        """), ["0388dace60b6a392f328c2b971b2fe78ab6e47d42cec13bdf53a67b21257bddf", "secret ☕",
               "crypto.decrypt: authentication failed (wrong key, iv, additional data or a changed ciphertext)"])
    check_result("Headers, Request and Response behave as in browsers", run(conn, project, """
        const headers = new Headers([["X-B", "2"], ["x-a", " 1 "]]);
        headers.append("x-b", "3");
        const request = new Request("https://example.com/api", { method: "post", headers, body: "hi" });
        const response = Response.json({ n: 1 }, { status: 201 });
        const copy = response.clone();
        const first = await response.json();
        let second = "read twice";
        try { await response.text(); } catch (e) { second = e.name; }
        return [[...headers].join(";"), request.method, request.headers.get("content-type"), await request.text(),
            response.status, response.ok, first.n, second, await copy.text()];
        """), ["x-a,1;x-b,2, 3", "POST", "text/plain;charset=UTF-8", "hi", 201, True, 1, "TypeError", '{"n":1}'])
    check_result("AbortController, events and DOMException", run(conn, project, """
        const controller = new AbortController();
        const seen = [];
        controller.signal.addEventListener("abort", (e) => seen.push(e.type), { once: true });
        controller.abort();
        controller.abort();
        const reason = controller.signal.reason;
        const timeout = await new Promise((resolve) => AbortSignal.timeout(10).onabort = (e) => resolve(e.target.reason));
        return [seen, reason instanceof DOMException, reason.name, reason.code, timeout.name];
        """), [["abort"], True, "AbortError", 20, "TimeoutError"])
    check_result("crypto.timingSafeEqual compares digests and refuses unequal lengths", run(conn, project, """
        const expected = crypto.hmac("sha-256", "key", "payload", "buffer");
        const same = crypto.timingSafeEqual(expected, crypto.hmac("sha-256", "key", "payload", "buffer"));
        const other = crypto.timingSafeEqual(expected, crypto.hmac("sha-256", "key", "tampered", "buffer"));
        let short = "accepted";
        try { crypto.timingSafeEqual(expected, expected.subarray(1)); } catch (e) { short = e.name; }
        return [same, other, short];
        """), [True, False, "RangeError"])


def _echoed(conn: bu.Conn, project: str, base_url: str, body: str) -> tuple:
    response = run(conn, project, "import args from 'args';\n"
                                  "const res = await fetch(args.url, { method: 'POST', body: " + body + " });\n"
                                  "return await res.json();", {"url": f"{base_url}/echo-raw"})
    result = response.get("result") or {}
    return result.get("contentType") or "", base64.b64decode(result.get("body") or ""), response


def test_fetch_web_bodies(conn: bu.Conn, project: str, base_url: str):
    section("fetch sends URLSearchParams, Blob and FormData bodies")
    content_type, body, response = _echoed(conn, project, base_url,
                                           "new URLSearchParams({ q: 'a b', lang: 'es-ñ' })")
    check("URLSearchParams goes form-encoded", content_type == "application/x-www-form-urlencoded;charset=UTF-8"
          and urllib.parse.parse_qs(body.decode()) == {"q": ["a b"], "lang": ["es-ñ"]}, f"{content_type!r} {body!r} {response}")
    content_type, body, response = _echoed(conn, project, base_url,
                                           "new Blob(['{\"ok\":true}'], { type: 'application/json' })")
    check("a Blob carries its bytes and type", content_type == "application/json" and body == b'{"ok":true}',
          f"{content_type!r} {body!r} {response}")
    content_type, body, response = _echoed(conn, project, base_url, """(() => {
        const form = new FormData();
        form.append("title", "línea 1\\nlínea 2");
        form.append("upload", new Blob([new Uint8Array([0, 1, 254, 255])], { type: "image/png" }), "pixel.png");
        return form;
    })()""")
    message = email.message_from_bytes(f"Content-Type: {content_type}\r\n\r\n".encode() + body,
                                       policy=email.policy.HTTP)
    parts = {part.get_param("name", header="content-disposition"): part for part in message.iter_parts()}
    check("FormData goes multipart/form-data and Python's email parser reads both parts",
          content_type.startswith("multipart/form-data; boundary=") and set(parts) == {"title", "upload"}
          and parts["title"].get_payload(decode=True) == "línea 1\r\nlínea 2".encode()
          and parts["upload"].get_filename() == "pixel.png" and parts["upload"].get_content_type() == "image/png"
          and parts["upload"].get_content() == bytes([0, 1, 254, 255]),
          f"{content_type!r} {body[:200]!r} {response}")
    blob = run(conn, project, "import args from 'args';\nconst blob = await (await fetch(args.url)).blob();\n"
                              "return [blob.size, blob.type, (await blob.bytes())[255]];", {"url": f"{base_url}/bytes"})
    check_result("res.blob() is typed by the response's Content-Type", blob, [256, "application/octet-stream", 255])


def test_fetch_answers_a_response(conn: bu.Conn, project: str, base_url: str):
    section("fetch answers a Response, takes a Request and cancels through an AbortSignal")
    check_result("a fetched Response has Headers, a read-once body and clone()", run(conn, project, """
        import args from "args";
        const res = await fetch(new URL("/hello", args.url));
        const copy = res.clone();
        const text = await res.text();
        let again = "read twice";
        try { await res.text(); } catch (e) { again = e.message; }
        let frozen = "changed";
        try { res.headers.set("x", "1"); } catch (e) { frozen = e.name; }
        return [res instanceof Response, res.headers.get("Content-Type"), text, await copy.text(), res.bodyUsed,
            again, frozen];
        """, {"url": base_url}), [True, "text/plain", "hello", "hello", True,
                                  "Body is unusable: Body has already been consumed.", "TypeError"])
    content_type, body, response = _echoed(conn, project, base_url, "'plain ☕'")
    check("a string body goes as text/plain;charset=UTF-8", content_type == "text/plain;charset=UTF-8"
          and body == "plain ☕".encode(), f"{content_type!r} {body!r} {response}")
    check_result("a Request is a valid fetch input, and init overrides its headers", run(conn, project, """
        import args from "args";
        const request = new Request(args.url + "/echo-raw", { method: "POST", body: "{}",
            headers: { "content-type": "application/json" } });
        const res = await fetch(request, { headers: { "content-type": "application/x-test" } });
        return (await res.json()).contentType;
        """, {"url": base_url}), "application/x-test")
    check_result("an AbortSignal.timeout rejects a slow fetch with a TimeoutError before the fetch timeout",
                 run(conn, project, """
        import args from "args";
        const started = Date.now();
        try {
            await fetch(args.url + "/slow", { signal: AbortSignal.timeout(200) });
            return "answered";
        } catch (e) {
            return [e.name, e instanceof DOMException, Date.now() - started < 1500];
        }
        """, {"url": base_url}), ["TimeoutError", True, True])
    check_result("an already aborted signal rejects with its reason without sending anything", run(conn, project, """
        import args from "args";
        return await fetch(args.url + "/hello", { signal: AbortSignal.abort("stop") }).catch((reason) => reason);
        """, {"url": base_url}), "stop")
    check_result("Response.formData() parses a multipart body fetch sent", run(conn, project, """
        import args from "args";
        const form = new FormData();
        form.append("title", "hola ☕");
        form.append("upload", new Blob([new Uint8Array([0, 255])], { type: "image/png" }), "pixel.png");
        const echoed = await (await fetch(args.url + "/echo-raw", { method: "POST", body: form })).json();
        const bytes = Uint8Array.from(atob(echoed.body), (c) => c.charCodeAt(0));
        const parsed = await new Response(bytes, { headers: { "content-type": echoed.contentType } }).formData();
        const upload = parsed.get("upload");
        return [parsed.get("title"), upload.name, upload.type, [...await upload.bytes()]];
        """, {"url": base_url}), ["hola ☕", "pixel.png", "image/png", [0, 255]])


class ProxyFixture:
    def __init__(self):
        self.requests = []
        seen = self.requests

        # noinspection PyPep8Naming
        class Handler(http.server.BaseHTTPRequestHandler):
            # noinspection PyShadowingBuiltins
            def log_message(self, format, *args):
                pass

            def do_GET(self):
                seen.append(self.requestline)
                payload = json.dumps({"via": "proxy", "requestLine": self.requestline}).encode()
                self.send_response(200)
                self.send_header("content-type", "application/json")
                self.send_header("content-length", str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.port = self.server.server_address[1]
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def stop(self):
        self.server.shutdown()
        self.server.server_close()


def test_fetch_through_proxy(conn: bu.Conn, project: str, proxy: ProxyFixture, fixture_port: int):
    section("fetch through scriptFetchProxy")
    script = "import args from 'args';\nconst res = await fetch(args.url);\nreturn await res.json();"
    check_result("a host that only the proxy can resolve, listed exactly, goes through the proxy",
                 run(conn, project, script, {"url": "http://intranet.invalid/report?id=7"}),
                 {"via": "proxy", "requestLine": "GET http://intranet.invalid/report?id=7 HTTP/1.1"})
    check_result("a resolvable host goes through the proxy too",
                 run(conn, project, script, {"url": f"http://127.0.0.1:{fixture_port}/hello"}),
                 {"via": "proxy", "requestLine": f"GET http://127.0.0.1:{fixture_port}/hello HTTP/1.1"})
    refused = run(conn, project, script, {"url": "http://other.invalid/"})
    check("a host outside the allowlist never reaches the proxy",
          refused.get("status") == "ERROR" and "host not allowed" in (refused.get("message") or "")
          and not any("other.invalid" in line for line in proxy.requests), f"got {refused} {proxy.requests}")
