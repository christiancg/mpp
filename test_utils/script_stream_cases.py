import base64
import gzip

import base_utils as bu
from base_utils import check, check_result, section

WEB_STREAMS = """const source = new ReadableStream({ start(c) { ["a", "b", "c"].forEach((x) => c.enqueue(x)); c.close(); } });
const [left, right] = source.tee();
const upper = left.pipeThrough(new TransformStream({ transform(chunk, c) { c.enqueue(chunk.toUpperCase()); } }));
const collected = [];
await upper.pipeTo(new WritableStream({ write(chunk) { collected.push(chunk); } }));
const iterated = [];
for await (const chunk of right) iterated.push(chunk);
const encoded = new Blob(["héllo"]).stream().pipeThrough(new TextDecoderStream()).pipeThrough(new TextEncoderStream());
return [collected, iterated, await new Response(encoded).text()];"""

GZIP_OUT = """import args from "args";
const stream = new Blob([args.text]).stream().pipeThrough(new CompressionStream("gzip"));
return btoa(String.fromCharCode(...new Uint8Array(await new Response(stream).arrayBuffer())));"""

GZIP_IN = """import args from "args";
const bytes = Uint8Array.from(atob(args.gz), (c) => c.charCodeAt(0));
return await new Response(new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"))).text();"""

NODE_STREAMS = """import { Readable, Transform, Writable } from "node:stream";
import { pipeline } from "stream/promises";
import zlib from "zlib";
const out = [];
await pipeline(Readable.from(["node ", "stream ", "pipeline"]),
    new Transform({ transform(chunk, encoding, callback) { callback(null, chunk.toString().toUpperCase()); } }),
    zlib.createGzip(), zlib.createGunzip(),
    new Writable({ write(chunk, encoding, callback) { out.push(chunk.toString()); callback(); } }));
const helpers = await Readable.from([1, 2, 3, 4]).filter((n) => n % 2 === 0).map((n) => n * 10).toArray();
return [out.join(""), helpers];"""

FS_STREAMS = """import fs from "fs";
import zlib from "zlib";
import { pipeline } from "stream/promises";
fs.writeFileSync("/streams/plain.txt", "streamed ".repeat(200), { flag: "w" });
await pipeline(fs.createReadStream("/streams/plain.txt", { highWaterMark: 256 }), zlib.createGzip(),
    fs.createWriteStream("/streams/plain.txt.gz"));
const chunks = [];
for await (const chunk of fs.createReadStream("/streams/plain.txt.gz").pipe(zlib.createGunzip())) chunks.push(chunk);
return [Buffer.concat(chunks).toString().length, fs.statSync("/streams/plain.txt.gz").size < 1800];"""


def run(conn: bu.Conn, script: str, project: str, args=None) -> dict:
    payload = {"type": "RUN_SCRIPT", "projectName": project, "script": script}
    if args is not None:
        payload["args"] = args
    return conn.send(payload)


def test_streams(conn: bu.Conn, project: str, base_url: str, fixture):
    section("Streams: WHATWG streams, compression and node:stream")
    check_result("tee, pipeThrough, pipeTo, async iteration and the text streams work end to end",
                 run(conn, WEB_STREAMS, project), [["A", "B", "C"], ["a", "b", "c"], "héllo"])
    text = "stream me " * 50
    compressed = run(conn, GZIP_OUT, project, {"text": text})
    gunzipped = gzip.decompress(base64.b64decode(compressed.get("result") or "")).decode() if compressed.get(
        "result") else None
    check("CompressionStream gzip output decompresses with Python's gzip", gunzipped == text, f"{compressed}")
    check_result("Python's gzip output decompresses through DecompressionStream",
                 run(conn, GZIP_IN, project, {"gz": base64.b64encode(gzip.compress(text.encode())).decode()}),
                 text)
    check_result("node:stream pipeline runs a Transform and zlib streams, and the iterator helpers chain",
                 run(conn, NODE_STREAMS, project), ["NODE STREAM PIPELINE", [20, 40]])

    section("Streams: fetch bodies stream both ways")
    check_result("an endless body is read in chunks and cancelled, so the run finishes",
                 run(conn, f"const res = await fetch('{base_url}/endless');\n"
                          "const reader = res.body.getReader(); let total = 0;\n"
                          "for (let i = 0; i < 3; i++) total += (await reader.read()).value.length;\n"
                          "await reader.cancel(); return total > 0;", project), True)
    check_result("a body over scriptFetchMaxResponseBytes streams through res.body while text() refuses it",
                 run(conn, f"const res = await fetch('{base_url}/big'); let total = 0;\n"
                          "for await (const chunk of res.body) total += chunk.length;\n"
                          f"const capped = await (await fetch('{base_url}/big')).text().catch((e) => e.message);\n"
                          "return [total, capped];", project),
                 [4096, "fetch response exceeds maximum size"])
    before = len(fixture.chunked)
    check_result("a ReadableStream request body is uploaded chunked",
                 run(conn, f"const parts = ['up', 'load', 'ed']; const encoder = new TextEncoder();\n"
                          "const body = new ReadableStream({ pull(c) { const next = parts.shift();\n"
                          "  if (next === undefined) c.close(); else c.enqueue(encoder.encode(next)); } });\n"
                          f"const res = await fetch('{base_url}/echo-chunked', {{ method: 'POST', body, duplex: 'half' }});\n"
                          "return await res.text();", project), "uploaded")
    check("… with Transfer-Encoding: chunked", fixture.chunked[before:] == ["chunked"], f"{fixture.chunked}")
    check_result("a stream body without duplex: 'half' is refused",
                 run(conn, f"return fetch('{base_url}/echo-chunked', {{ method: 'POST', body: new ReadableStream() }})\n"
                          "  .then(() => 'sent', (e) => e.message.includes('duplex'));", project), True)


def test_fs_streams(conn: bu.Conn, project: str):
    section("Streams: fs.createReadStream and createWriteStream on project files")
    check_result("a file streams through gzip into another file and back",
                 run(conn, "import fs from 'fs'; fs.mkdirSync('/streams', { recursive: true }); return 'ok';",
                          project), "ok")
    check_result("1800 bytes round-trip through createReadStream, createGzip and createWriteStream",
                 run(conn, FS_STREAMS, project), [1800, True])
