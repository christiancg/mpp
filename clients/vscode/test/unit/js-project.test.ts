import { mkdtempSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ensureJsConfig, JS_CONFIG_FILE, prepareJsProject, TYPES_FOLDER } from "../../src/core/js-project.js";
import { itemOf } from "../../src/core/layout.js";
import { localPaths } from "../../src/core/local.js";
import {
    COMPILING_TIMEOUT_MS,
    DECLARATIONS_FOLDER as DECLARATIONS,
    typeErrors,
    writeProcedure,
} from "./support/js-check.js";

let root: string;

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-js-project-"));
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

function procedure(name: string, source: string): void {
    writeProcedure(root, name, source);
}

function diagnostics(): string[] {
    return typeErrors(root);
}

describe("js project", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("maps procedures/<name> imports onto the mirrored procedure files", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure("lib", "export function double(n = 0) { return n * 2; }\n");
        procedure(
            "main",
            [
                'import { double } from "procedures/lib";',
                "/** @type {number} */",
                "const four = double(2);",
                "return four;",
            ].join("\n"),
        );
        expect(diagnostics()).toEqual([]);
    });

    test("types every built-in module, by default and by named import", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'import db from "db";',
                'import { aggregate } from "db";',
                'import args from "args";',
                'import script from "script";',
                'import { next, reject } from "middleware";',
                'const order = db.findById(db.name, args.id, "o1");',
                "/** @type {string | undefined} */",
                "const id = order?._id;",
                'const rows = aggregate(db.name, "orders", [',
                '    { type: "FILTER", operator: { fieldOperatorType: "EQUALS", field: "status", value: "open" } },',
                '    { type: "SORT", field: "name", ascending: true },',
                "]);",
                "/** @type {number} */",
                'const updated = db.updateWhere(db.name, "orders", { conjunctionType: "AND", operators: [] }, { a: 1 });',
                "/** @type {string[]} */",
                'const ids = db.bulkSave(db.name, "orders", [{ a: 1 }]).insertedIds;',
                "/** @type {string[]} */",
                'const added = db.bulkInsert(db.name, "orders", [{ _id: "o-1" }]).insertedIds;',
                "const total = db.transaction(() => 3) + 1;",
                'for (const row of db.cursor(db.name, "orders", [], { batchSize: 10 })) { rows.push(row); }',
                'const lib = script.importText("export const x = 1;");',
                "/** @type {import('args').EntrypointArgs} */",
                "const http = args;",
                'if (http.headers["x"] === undefined) { reject(401, { error: "no" }, { "www-authenticate": "Bearer" }); }',
                "next({ locals: { user: lib.x } });",
                "return { id, rows, updated, ids, added, total, path: http.path };",
            ].join("\n"),
        );
        expect(diagnostics()).toEqual([]);
    });

    test("the declarations are real types, so a misuse is reported", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'import db from "db";',
                "/** @type {string} */",
                'const count = db.deleteWhere(db.name, "orders", { script: "" });',
                'db.findById(db.name, "orders", 5);',
                "db.nope();",
                "return count;",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(3);
    });

    test("fetch takes ca, cert and key strings on top of the standard request options, and net takes cert and key", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'import args from "args";',
                'import net from "net";',
                'const ok = await fetch(args.url, { method: "GET", ca: "CA", cert: "CERT", key: "KEY", body: new Uint8Array(2) });',
                "/** @type {ArrayBuffer} */",
                "const buffer = await ok.arrayBuffer();",
                'const conn = await net.connect({ host: "db", port: 5432, tls: true, cert: "CERT", key: "KEY" });',
                'await conn.startTls({ cert: "CERT", key: "KEY" });',
                "await fetch(args.url, { ca: 42 });",
                "return ok.status + buffer.byteLength;",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(1);
    });

    test("the crypto global carries hash, hmac, pbkdf2, sign and verify", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'import args from "args";',
                "/** @type {string} */",
                'const jwtSignature = crypto.sign("ES256", args.key, "header.payload", "base64url");',
                "/** @type {Uint8Array} */",
                'const raw = crypto.sign("RS256", args.key, new Uint8Array(4), "buffer");',
                "/** @type {boolean} */",
                'const valid = crypto.verify("PS256", args.pub, "data", raw);',
                "/** @type {string} */",
                'const digest = crypto.hash("sha256", "abc", "base64url") + crypto.hmac("sha256", "k", "v");',
                "/** @type {Uint8Array} */",
                'const derived = crypto.pbkdf2("sha-256", "pw", "salt", 1000, 32, "buffer");',
                'crypto.sign("HS256", args.key, "x");',
                "return { jwtSignature, valid, digest, length: derived.length };",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(1);
    });

    test("zlib and node:zlib are typed, by default and by named import", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'import zlib from "zlib";',
                'import { gunzipSync, crc32, constants } from "node:zlib";',
                "/** @type {Uint8Array} */",
                'const packed = zlib.gzipSync("text", { level: constants.Z_BEST_COMPRESSION });',
                "/** @type {Uint8Array} */",
                "const unpacked = gunzipSync(packed, { maxOutputLength: 1024 });",
                "/** @type {number} */",
                "const checksum = crc32(unpacked, crc32(new Uint8Array(1)));",
                'zlib.gzipSync("text", { levle: 9 });',
                "return { checksum, size: zlib.inflateRawSync(zlib.deflateRawSync(new ArrayBuffer(4))).length };",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(1);
    });

    test("crypto.encrypt and crypto.decrypt are typed, and the web globals come from the DOM library", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                "const key = crypto.getRandomValues(new Uint8Array(32));",
                "const iv = crypto.getRandomValues(new Uint8Array(12));",
                "/** @type {Uint8Array<ArrayBuffer>} */",
                'const sealed = crypto.encrypt("aes-256-gcm", key, "secret", { iv, additionalData: "aad" });',
                "/** @type {string} */",
                'const text = crypto.encrypt("aes-256-gcm", key, "secret", { iv, encoding: "base64" });',
                "/** @type {Uint8Array} */",
                'const opened = crypto.decrypt("aes-256-gcm", key, text, { iv, encoding: "base64" });',
                'const url = new URL("/x?a=1", "https://h");',
                'url.searchParams.append("b", "2");',
                "const form = new FormData();",
                'form.append("file", new Blob([sealed], { type: "application/octet-stream" }), "s.bin");',
                'const encoded = new TextEncoder().encode(atob(btoa("x")));',
                'crypto.encrypt("aes-256-cbc", key, "x", { iv });',
                "return { size: opened.length, href: url.href, bytes: new TextDecoder().decode(encoded), form };",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(1);
    });

    test("crypto.timingSafeEqual is typed, and fetch, Headers, Response and AbortSignal come from the DOM library", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'const expected = crypto.hmac("sha-256", "key", "payload", "buffer");',
                '/** @type {boolean} */ const same = crypto.timingSafeEqual(expected, crypto.hmac("sha-256", "key", "payload", "buffer"));',
                'crypto.timingSafeEqual("a", "b");',
                'return fetch(new Request("https://h/x"), { signal: AbortSignal.timeout(1000) }).then((res) => {',
                "    /** @type {string | null} */",
                '    const type = res.headers.get("content-type");',
                '    const made = Response.json({ ok: true }, { headers: new Headers({ "x-a": "1" }) }).status;',
                "    return res.clone().text().then((text) => ({ same, type, text, made }));",
                "});",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(1);
    });

    test("turns off automatic type acquisition, so npm's @types/node never merges into the engine's modules", async () => {
        await prepareJsProject(root, DECLARATIONS);
        const config = JSON.parse(readFileSync(join(root, JS_CONFIG_FILE), "utf8")) as {
            compilerOptions: { types: string[] };
            typeAcquisition: { enable: boolean };
        };
        expect(config.typeAcquisition.enable).toBe(false);
        expect(config.compilerOptions.types).toEqual([]);
    });

    test("never overwrites a config the user already has", async () => {
        writeFileSync(join(root, JS_CONFIG_FILE), "{}\n");
        expect(await ensureJsConfig(root)).toBe(false);
        expect(readFileSync(join(root, JS_CONFIG_FILE), "utf8")).toBe("{}\n");
    });

    test("neither file is a mirror item, so neither is ever pushed", async () => {
        await prepareJsProject(root, DECLARATIONS);
        expect(itemOf(JS_CONFIG_FILE)).toBeUndefined();
        expect(await localPaths(root)).toEqual([]);
    });

    test("a write failure other than an existing file is reported", async () => {
        await expect(ensureJsConfig(join(root, "missing"))).rejects.toMatchObject({ code: "ENOENT" });
    });
});

describe("js project update typings", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("db.update and db.updateById take set and unset, and a set entry has exactly one source", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'import db from "db";',
                "/** @type {import('db').Changes} */",
                "const changes = {",
                "    set: [",
                '        { field: "status", value: "sold" },',
                '        { field: "note", value: null },',
                '        { field: "oldPrice", fromField: "price" },',
                '        { field: "stock", operator: { type: "SUBTRACT", operands: ["stock", 1] } },',
                "    ],",
                '    unset: ["reservedBy"],',
                "};",
                "/** @type {number} */",
                'const updated = db.update(db.name, "orders", { script: "" }, changes);',
                "/** @type {boolean} */",
                'const found = db.updateById(db.name, "orders", "o-1", { unset: ["note"] });',
                'db.updateById(db.name, "orders", "o-1", { set: [{ field: "a", value: 1, fromField: "b" }] });',
                'db.updateById(db.name, "orders", "o-1", { set: [{ field: "a" }] });',
                'db.updateById(db.name, "orders", "o-1", { set: [{ field: "a", operator: { type: "NOPE" } }] });',
                'db.update(db.name, "orders", { script: "" }, { status: "sold" });',
                "return { updated, found };",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(4);
    });
});

describe("js project crypto typings", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("crypto.sign and verify take a JWK or a CryptoKey, and crypto.subtle comes from the DOM library", async () => {
        await prepareJsProject(root, DECLARATIONS);
        procedure(
            "main",
            [
                'const jwk = { kty: "OKP", crv: "Ed25519", x: "11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo" };',
                '/** @type {boolean} */ const ok = crypto.verify("EdDSA", jwk, "data", "00");',
                'crypto.sign("ES256", 5, "x");',
                'return crypto.subtle.importKey("jwk", jwk, "Ed25519", false, ["verify"]).then((key) => {',
                "    /** @type {CryptoKey} */ const typed = key;",
                '    return crypto.subtle.verify("Ed25519", typed, new Uint8Array(64), new Uint8Array(0)).then((valid) => ({ ok, valid }));',
                "});",
            ].join("\n"),
        );
        expect(diagnostics()).toHaveLength(1);
    });
});

describe("js project declarations", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("copies every declaration file, rewrites one only when it changed and drops one that is gone", async () => {
        await prepareJsProject(root, DECLARATIONS);
        const folder = join(root, TYPES_FOLDER);
        const shipped = readdirSync(DECLARATIONS).filter((name) => name.endsWith(".d.ts"));
        expect(shipped.length).toBeGreaterThan(1);
        expect(readdirSync(folder).sort()).toEqual([...shipped].sort());
        const path = join(folder, "mpp-modules.d.ts");
        expect(readFileSync(path, "utf8")).toBe(readFileSync(join(DECLARATIONS, "mpp-modules.d.ts"), "utf8"));
        const written = statSync(path).mtimeMs;
        await prepareJsProject(root, DECLARATIONS);
        expect(statSync(path).mtimeMs).toBe(written);
        writeFileSync(path, "stale");
        writeFileSync(join(folder, "mpp-retired.d.ts"), "declare const gone: number;");
        writeFileSync(join(folder, "notes.txt"), "kept");
        await prepareJsProject(root, DECLARATIONS);
        expect(readFileSync(path, "utf8")).toBe(readFileSync(join(DECLARATIONS, "mpp-modules.d.ts"), "utf8"));
        expect(readdirSync(folder).sort()).toEqual([...shipped, "notes.txt"].sort());
    });
});
