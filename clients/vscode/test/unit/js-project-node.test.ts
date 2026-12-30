import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { prepareJsProject } from "../../src/core/js-project.js";
import { COMPILING_TIMEOUT_MS, DECLARATIONS_FOLDER, typeErrors, writeProcedure } from "./support/js-check.js";

let root: string;

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-js-node-"));
    await prepareJsProject(root, DECLARATIONS_FOLDER);
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

function check(lines: string[]): string[] {
    writeProcedure(root, "main", lines);
    return typeErrors(root);
}

describe("node module typings", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("fs, fs/promises and their node: names are typed in all three styles", () => {
        const errors = check([
            'import fs from "fs";',
            'import { readdirSync, promises } from "node:fs";',
            'import fsp from "fs/promises";',
            'import { readFile } from "node:fs/promises";',
            'fs.mkdirSync("/reports", { recursive: true });',
            'fs.writeFileSync("/reports/a.csv", "a,b", { flag: "wx" });',
            "/** @type {Buffer} */",
            'const bytes = fs.readFileSync("/reports/a.csv");',
            "/** @type {string} */",
            'const text = fs.readFileSync("/reports/a.csv", "utf8");',
            '/** @type {import("fs").Dirent[]} */',
            'const entries = readdirSync("/", { withFileTypes: true });',
            '/** @type {import("fs").Stats | undefined} */',
            'const missing = fs.statSync("/x", { throwIfNoEntry: false });',
            'fs.accessSync("/reports", fs.constants.R_OK);',
            'fs.readFile("/a", "utf8", (error, value) => { if (error) { return error.code; } return value.length; });',
            "/** @type {Promise<string>} */",
            'const later = readFile("/a", { encoding: "utf8" });',
            'const listed = await fsp.readdir("/");',
            'await promises.rm("/reports", { recursive: true, force: true });',
            "return { bytes, text, entries, missing, later, listed, exists: fs.existsSync(text) };",
        ]);
        expect(errors).toEqual([]);
    });

    test("the fs functions that throw ENOSYS are not offered, and a wrong flag is reported", () => {
        const errors = check([
            'import fs from "fs";',
            'fs.watch("/");',
            'fs.openSync("/a", "r");',
            'fs.realpathSync("/a");',
            'fs.writeFileSync("/a", "x", { flag: "r+" });',
        ]);
        expect(errors).toHaveLength(4);
    });

    test("Buffer is a global and the buffer and path modules are typed", () => {
        const errors = check([
            'import { Buffer as Imported, kMaxLength, constants } from "node:buffer";',
            'import path from "path";',
            'import { join, posix } from "node:path/posix";',
            'const data = Buffer.from("hi", "utf8");',
            "/** @type {string} */",
            'const encoded = Buffer.concat([data, Imported.alloc(2)]).toString("base64url");',
            "data.writeUInt32BE(7, 0);",
            "/** @type {bigint} */",
            "const big = Buffer.alloc(8).readBigUInt64LE(0);",
            "/** @type {Uint8Array} */",
            "const view = data.subarray(1);",
            "/** @type {import('path').ParsedPath} */",
            'const parsed = path.parse(join("/a", "b.txt"));',
            "return { encoded, big, view, parsed, max: kMaxLength + constants.MAX_LENGTH, sep: posix.sep };",
        ]);
        expect(errors).toEqual([]);
    });

    test("an unknown encoding, path.win32 and buffer.transcode are reported", () => {
        const errors = check([
            'import path from "path";',
            'import buffer from "buffer";',
            'Buffer.from("x", "utf32");',
            "path.win32;",
            "buffer.transcode;",
        ]);
        expect(errors).toHaveLength(3);
    });

    test("events and util are typed, statics included", () => {
        const errors = check([
            'import EventEmitter, { once } from "node:events";',
            'import { format, inspect, promisify, types } from "util";',
            "class Jobs extends EventEmitter {}",
            "const jobs = new Jobs();",
            'jobs.on("done", (id) => id).setMaxListeners(20);',
            "EventEmitter.defaultMaxListeners = 5;",
            'const [value] = await once(jobs, "done");',
            "/** @param {number} n @param {(error: Error | null, value: number) => void} done */",
            "const slow = (n, done) => setTimeout(() => done(null, n * 2), 0);",
            "/** @type {number} */",
            "const doubled = await promisify(slow)(21);",
            "/** @type {string} */",
            'const text = format("%s=%d", "a", 1) + inspect({ a: 1 }, { depth: 4, compact: false });',
            "return { value, doubled, text, promise: types.isPromise(value), custom: inspect.custom };",
        ]);
        expect(errors).toEqual([]);
    });

    test("url and querystring are typed, with the WHATWG URL re-exported", () => {
        const errors = check([
            'import url, { URL as Whatwg, fileURLToPath } from "url";',
            'import { parse, stringify } from "node:querystring";',
            "/** @type {import('url').ParsedQuery} */",
            'const query = url.parse("https://h/p?a=1", true).query;',
            "/** @type {string | null} */",
            'const host = url.parse("https://h:81/p").host;',
            'const path = fileURLToPath(new Whatwg("file:///tmp/a"));',
            "/** @type {string | string[]} */",
            'const repeated = parse("a=1&a=2").a ?? "";',
            'const encoded = stringify({ q: "ä b", n: 1, list: ["x", "y"] });',
            'return { query, host, path, repeated, encoded, resolved: url.resolve("https://a/b/c", "../d") };',
        ]);
        expect(errors).toEqual([]);
    });

    test("node:crypto is typed: hashes, ciphers, KDFs, keys and signatures", () => {
        const errors = check([
            'import crypto, { createHash, generateKeyPairSync, KeyObject, scryptSync, timingSafeEqual } from "node:crypto";',
            "/** @type {string} */",
            'const digest = createHash("sha256").update("abc").digest("hex");',
            "/** @type {Buffer} */",
            'const mac = crypto.createHmac("sha256", "key").update(Buffer.from("abc")).digest();',
            "const salt = crypto.randomBytes(16);",
            'const same = timingSafeEqual(scryptSync("pw", salt, 32, { N: 2048 }), scryptSync("pw", salt, 32));',
            'const cipher = crypto.createCipheriv("aes-256-gcm", crypto.randomBytes(32), crypto.randomBytes(12));',
            '/** @type {string} */ const sealed = cipher.update("x", "utf8", "base64") + cipher.final("base64");',
            'const { privateKey, publicKey } = generateKeyPairSync("ed25519");',
            "/** @type {Buffer} */",
            'const signature = crypto.sign(null, Buffer.from("m"), privateKey);',
            '/** @type {boolean} */ const valid = crypto.verify(null, "m", publicKey, signature);',
            '/** @type {JsonWebKey} */ const jwk = publicKey.export({ format: "jwk" });',
            'const fromJwk = crypto.createPublicKey({ key: jwk, format: "jwk" });',
            "/** @type {KeyObject} */ const secret = crypto.createSecretKey(Buffer.alloc(32));",
            '/** @type {ArrayBuffer} */ const derived = crypto.hkdfSync("sha256", secret, "salt", "info", 32);',
            "/** @type {SubtleCrypto} */ const subtle = crypto.subtle;",
            "return { digest, mac, same, sealed, valid, equal: fromJwk.equals(publicKey), derived, subtle };",
        ]);
        expect(errors).toEqual([]);
    });

    test("what node:crypto leaves out is not offered", () => {
        const errors = check([
            'import crypto from "crypto";',
            'crypto.createECDH("prime256v1");',
            "crypto.X509Certificate;",
            'crypto.createHash("sha256").digest("hex").nope;',
        ]);
        expect(errors).toHaveLength(3);
    });
});

describe("node module typings: every module and the stream surface", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("every module is a real type, so a member it doesn't have is reported", () => {
        const modules = [
            "fs",
            "node:fs",
            "fs/promises",
            "node:fs/promises",
            "buffer",
            "node:buffer",
            "path",
            "node:path",
            "path/posix",
            "node:path/posix",
            "events",
            "node:events",
            "util",
            "node:util",
            "url",
            "node:url",
            "querystring",
            "node:querystring",
            "crypto",
            "node:crypto",
            "stream",
            "node:stream",
            "stream/promises",
            "node:stream/promises",
            "stream/web",
            "node:stream/web",
        ];
        const errors = check([
            ...modules.map((specifier, index) => `import m${index} from "${specifier}";`),
            ...modules.map((_, index) => `m${index}.notThere;`),
            "new Geo(1, 2).notThere;",
        ]);
        expect(errors).toHaveLength(modules.length + 1);
        expect(errors.every((error) => error.includes("notThere"))).toBe(true);
    });

    test("node:stream, fs and zlib streams and the web streams are typed", () => {
        const errors = check([
            'import { Readable, Transform, Writable } from "node:stream";',
            'import { pipeline } from "stream/promises";',
            'import { ReadableStream as WebReadable } from "stream/web";',
            'import fs from "fs";',
            'import zlib from "zlib";',
            "const upper = new Transform({",
            "    transform(chunk, encoding, callback) {",
            "        callback(null, String(chunk).toUpperCase());",
            "    },",
            "});",
            "const sink = new Writable({",
            "    write(chunk, encoding, callback) {",
            "        callback();",
            "    },",
            "});",
            "const gzip = zlib.createGzip({ level: 9 });",
            'await pipeline(fs.createReadStream("/in.txt", { start: 2 }), gzip, upper, sink);',
            "/** @type {number} */",
            "const consumed = gzip.bytesWritten;",
            'const listeners = sink.rawListeners("finish").length + upper.readableBuffer.length + sink.writableBuffer.length;',
            "const aborted = upper.writableAborted;",
            'const fromWeb = WebReadable.from(["a", "b"]);',
            "/** @type {number[]} */",
            "const doubled = await Readable.from([1, 2]).map((n) => n * 2).toArray();",
            'const writer = fs.createWriteStream("/out.txt", { flags: "a" });',
            'writer.end("done");',
            "/** @type {ReadableStream} */",
            'const web = new Response("x").body ?? new WebReadable();',
            'const zipped = web.pipeThrough(new CompressionStream("gzip")).pipeThrough(new DecompressionStream("gzip"));',
            'const request = new Request("https://h/", { method: "POST", body: zipped, duplex: "half" });',
            '/** @type {"half"} */',
            "const duplex = request.duplex;",
            "return { doubled, duplex, bytes: writer.bytesWritten, consumed, listeners, aborted, fromWeb };",
        ]);
        expect(errors).toEqual([]);
    });

    test("the stream default export is the Stream class and the buffer and url extras are typed", () => {
        const errors = check([
            'import Stream, { Readable } from "stream";',
            'import buffer from "buffer";',
            'import url from "url";',
            "class Custom extends Stream {}",
            "const custom = new Custom();",
            'custom.on("data", () => undefined);',
            "/** @type {Readable} */",
            "const readable = Stream.Readable.from([1]);",
            'const blob = new buffer.Blob(["x"]);',
            'const resolved = url.parse("https://h/a").resolve("b");',
            'console.table([1]); console.count("c"); console.time("t"); console.timeEnd("t"); console.group("g");',
            'const phase = Event.AT_TARGET + new Event("x").BUBBLING_PHASE + DOMException.ABORT_ERR;',
            'const mode = new Request("https://h/").mode;',
            "return { readable, size: blob.size, resolved, phase, mode };",
        ]);
        expect(errors).toEqual([]);
    });

    test("the stream surface is a real type, so a misuse is reported", () => {
        const errors = check([
            'import { Readable } from "stream";',
            'import fs from "fs";',
            "Readable.from([1]).nope();",
            'fs.createReadStream("/a", { flags: "r+" });',
            'new CompressionStream("brotli2");',
        ]);
        expect(errors).toHaveLength(3);
    });

    test("the value types and db.delete are typed", () => {
        const errors = check([
            'import db from "db";',
            "const where = new Geo(45, -122);",
            "/** @type {string} */",
            "const hash = Geo.from(where).geoHash;",
            "/** @type {number | undefined} */",
            "const first = new Vector([1, 2, 3]).at(0);",
            "/** @type {Temporal.PlainDateTime} */",
            'const stored = DbDateTime.from("#datetime(2020-01-02T03:04:05)").toTemporal();',
            "/** @type {Temporal.PlainTime} */",
            "const time = new DbTime(10, 30).toTemporal();",
            'db.delete(db.name, "orders", "o1");',
            "return { hash, first, stored, time };",
        ]);
        expect(errors).toEqual([]);
    });
});
