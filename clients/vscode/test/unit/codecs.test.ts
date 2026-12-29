import { GeoPoint, LocalDateTime } from "mpp-client";
import { describe, expect, test } from "vitest";
import {
    bytesOf,
    CodecError,
    decodeDefinition,
    decodeDocument,
    decodeIndexes,
    decodeResource,
    decodeSchema,
    encodeDefinition,
    encodeDocument,
    encodeIndexes,
    encodeResource,
    fromPlain,
    isDefinitionKind,
    prettyJson,
    SECRET_VALUE_REFUSAL,
    textOf,
    toPlain,
} from "../../src/core/codecs.js";
import { ItemKind } from "../../src/core/layout.js";

const ENTRYPOINT = { kind: ItemKind.ENTRYPOINT, name: "getOrder" };

const LISTED_ENTRYPOINT = {
    url: "/shop/orders/{id}",
    version: 3,
    definer: "alice",
    enabled: true,
    procedureName: "getOrder",
    path: "/orders/{id}",
    method: "GET",
    name: "getOrder",
    timeoutMs: 5000,
    description: null,
    updatedAt: 1763710000000,
};

describe("definitions", () => {
    test("encode keeps only the definition's fields, in a fixed order, with a trailing newline", () => {
        const text = encodeDefinition("entrypoint", LISTED_ENTRYPOINT);
        expect(text).toBe(
            '{\n    "name": "getOrder",\n    "method": "GET",\n    "path": "/orders/{id}",\n    "procedureName": "getOrder",\n    "timeoutMs": 5000,\n    "enabled": true\n}\n',
        );
        for (const owned of ["url", "version", "definer", "updatedAt"]) {
            expect(text).not.toContain(owned);
        }
    });

    test("decode(encode(x)) gives back the definition and encode(decode(text)) the text", () => {
        const text = encodeDefinition("entrypoint", LISTED_ENTRYPOINT);
        const decoded = decodeDefinition("entrypoint", ENTRYPOINT, text);
        expect(decoded).toEqual({
            name: "getOrder",
            method: "GET",
            path: "/orders/{id}",
            procedureName: "getOrder",
            timeoutMs: 5000,
            enabled: true,
        });
        expect(encodeDefinition("entrypoint", decoded as never)).toBe(text);
    });

    test("a live entrypoint keeps live through encode and decode, and a non-boolean live is refused", () => {
        const text = encodeDefinition("entrypoint", { ...LISTED_ENTRYPOINT, live: true });
        expect(text).toContain('    "enabled": true,\n    "live": true\n}');
        const decoded = decodeDefinition("entrypoint", ENTRYPOINT, text);
        expect(decoded).toMatchObject({ name: "getOrder", method: "GET", live: true });
        expect(encodeDefinition("entrypoint", decoded as never)).toBe(text);
        expect(() =>
            decodeDefinition("entrypoint", ENTRYPOINT, '{"method":"GET","path":"/","procedureName":"p","live":"yes"}'),
        ).toThrow(/"live" must be a boolean/);
    });

    test("a missing name is taken from the file name", () => {
        const decoded = decodeDefinition(
            "mount",
            { kind: ItemKind.MOUNT, name: "site" },
            '{"pathPrefix":"/","directory":"/www"}',
        );
        expect(decoded).toEqual({ name: "site", pathPrefix: "/", directory: "/www" });
    });

    test("a name that differs from the file name is refused", () => {
        expect(() =>
            decodeDefinition(
                "entrypoint",
                ENTRYPOINT,
                '{"name":"other","method":"GET","path":"/","procedureName":"p"}',
            ),
        ).toThrow(/"name" is "other" but the file name says "getOrder"/);
    });

    test.each([
        ['{"method":"GET","path":"/"}', /"procedureName" is required/],
        ['{"method":5,"path":"/","procedureName":"p"}', /"method" must be a string/],
        ['{"method":"GET","path":"/","procedureName":"p","enabled":"yes"}', /"enabled" must be a boolean/],
        ['{"method":"GET","path":"/","procedureName":"p","procedure":{"name":"x"}}', /unknown field\(s\) "procedure"/],
        ["[]", /must hold a JSON object/],
        ["{", /is not valid JSON/],
    ])("%s is refused", (text, problem) => {
        expect(() => decodeDefinition("entrypoint", ENTRYPOINT, text)).toThrow(problem);
        expect(() => decodeDefinition("entrypoint", ENTRYPOINT, text)).toThrow(CodecError);
    });

    test("a trigger needs its events as an array of strings", () => {
        const trigger = { kind: ItemKind.TRIGGER, name: "audit", collection: "orders" };
        expect(() => decodeDefinition("trigger", trigger, '{"procedureName":"p","events":[1]}')).toThrow(
            /array of strings/,
        );
        expect(decodeDefinition("trigger", trigger, '{"procedureName":"p","events":["CREATED"]}')).toEqual({
            name: "audit",
            procedureName: "p",
            events: ["CREATED"],
        });
    });

    test("a middleware's match must be an object and null fields are dropped", () => {
        const middleware = { kind: ItemKind.MIDDLEWARE, name: "auth" };
        expect(() =>
            decodeDefinition("middleware", middleware, '{"phase":"INGRESS","procedureName":"p","match":[]}'),
        ).toThrow(/"match" must be an object/);
        expect(
            decodeDefinition("middleware", middleware, '{"phase":"INGRESS","procedureName":"p","description":null}'),
        ).toEqual({
            name: "auth",
            phase: "INGRESS",
            procedureName: "p",
        });
    });

    test("schedule arguments keep custom values", () => {
        const raw = { name: "s", procedureName: "p", args: { at: GeoPoint.of(1.5, 2) }, version: 1 };
        const text = encodeDefinition("schedule", raw);
        expect(text).toContain('"#geo(1.5,2)"');
        const decoded = decodeDefinition("schedule", { kind: ItemKind.SCHEDULE, name: "s" }, text);
        expect((decoded.args as { at: unknown }).at).toBeInstanceOf(GeoPoint);
    });

    test("only the five definition kinds are definitions", () => {
        expect(isDefinitionKind(ItemKind.ENTRYPOINT)).toBe(true);
        expect(isDefinitionKind(ItemKind.TRIGGER)).toBe(true);
        expect(isDefinitionKind(ItemKind.PROCEDURE)).toBe(false);
        expect(isDefinitionKind(ItemKind.FILE)).toBe(false);
    });
});

describe("resources", () => {
    const FLAGS = { kind: ItemKind.RESOURCE, name: "flags" };

    test("a config keeps its value and drops what the server owns", () => {
        const text = encodeResource({
            name: "flags",
            kind: "config",
            description: "toggles",
            enabled: true,
            version: 3,
            updatedBy: "alice",
            value: { beta: true, at: GeoPoint.of(1.5, 2) },
        });
        expect(JSON.parse(text)).toEqual({
            name: "flags",
            kind: "config",
            description: "toggles",
            enabled: true,
            value: { beta: true, at: "#geo(1.5,2)" },
        });
        expect(decodeResource(FLAGS, text)).toEqual({
            name: "flags",
            kind: "config",
            description: "toggles",
            enabled: true,
            value: { beta: true, at: GeoPoint.of(1.5, 2) },
        });
    });

    test("a config's null value is kept and a missing one is refused", () => {
        expect(JSON.parse(encodeResource({ name: "flags", kind: "config" }))).toEqual({
            name: "flags",
            kind: "config",
            value: null,
        });
        expect(decodeResource(FLAGS, '{"kind":"config","value":null}')).toEqual({
            name: "flags",
            kind: "config",
            value: null,
        });
        expect(() => decodeResource(FLAGS, '{"kind":"config"}')).toThrow('"value" is required');
    });

    test("a secret never holds a value, and one in the file is refused", () => {
        const text = encodeResource({ name: "key", kind: "secret", hasValue: true, enabled: false });
        expect(JSON.parse(text)).toEqual({ name: "key", kind: "secret", enabled: false });
        const item = { kind: ItemKind.RESOURCE, name: "key" };
        expect(decodeResource(item, text)).toEqual({ name: "key", kind: "secret", enabled: false });
        expect(() => decodeResource(item, '{"kind":"secret","value":"sk_live"}')).toThrow(SECRET_VALUE_REFUSAL);
    });

    test("a service keeps its options but not its source, exports, definer or instance", () => {
        const listed = {
            name: "pool",
            kind: "service",
            options: { callTimeoutMs: 5000 },
            exports: ["query"],
            definer: "alice",
            source: "export function query() {}",
            instance: { state: "running" },
        };
        expect(JSON.parse(encodeResource(listed))).toEqual({
            name: "pool",
            kind: "service",
            options: { callTimeoutMs: 5000 },
        });
        expect(JSON.parse(encodeResource({ ...listed, options: {} }))).toEqual({ name: "pool", kind: "service" });
        const item = { kind: ItemKind.RESOURCE, name: "pool" };
        expect(decodeResource(item, '{"kind":"service","options":{"idleTimeoutMs":1}}')).toEqual({
            name: "pool",
            kind: "service",
            options: { idleTimeoutMs: 1 },
        });
        expect(() => decodeResource(item, '{"kind":"service","source":"x"}')).toThrow('unknown field(s) "source"');
        expect(() => decodeResource(item, '{"kind":"service","options":[]}')).toThrow('"options" must be an object');
    });

    test("the kind is required and must be a known one", () => {
        expect(() => decodeResource(FLAGS, "{}")).toThrow('"kind" must be one of config, secret, service');
        expect(() => decodeResource(FLAGS, '{"kind":"cache"}')).toThrow(CodecError);
        expect(() => decodeResource(FLAGS, '{"kind":"config","name":"other","value":1}')).toThrow(
            'the file name says "flags"',
        );
    });
});

describe("documents and schemas", () => {
    const item = { kind: ItemKind.DOCUMENT, name: "o-1", collection: "orders" };

    test("custom values round-trip through their text form", () => {
        const document = {
            _id: "o-1",
            at: LocalDateTime.parse("2026-01-02T03:04:05"),
            where: GeoPoint.of(1, 2),
            tags: ["a"],
        };
        const text = encodeDocument(document);
        expect(text).toContain('"#datetime(2026-01-02T03:04:05)"');
        const decoded = decodeDocument(item, text);
        expect(decoded.at).toBeInstanceOf(LocalDateTime);
        expect(decoded.where).toEqual(GeoPoint.of(1, 2));
        expect(decoded.tags).toEqual(["a"]);
    });

    test("the _id must match the file name, and a missing one is filled in", () => {
        expect(decodeDocument(item, '{"total":3}')).toEqual({ _id: "o-1", total: 3 });
        expect(() => decodeDocument(item, '{"_id":"o-2"}')).toThrow(/"_id" is "o-2"/);
        expect(() => decodeDocument(item, '{"at":"#geo(200,0)"}')).toThrow(
            new CodecError(
                "data/orders/o-1.json",
                "holds an invalid value (latitude must be between -90 and 90, was 200)",
            ),
        );
    });

    test("a schema is any JSON object", () => {
        const schema = { kind: ItemKind.SCHEMA, name: "schema", collection: "orders" };
        expect(decodeSchema(schema, '{"type":"object"}')).toEqual({ type: "object" });
        expect(() => decodeSchema(schema, '"x"')).toThrow(CodecError);
    });
});

describe("helpers", () => {
    test("text and bytes", () => {
        expect(textOf("p", bytesOf("héllo"))).toBe("héllo");
        expect(() => textOf("p", new Uint8Array([0xff, 0xfe]))).toThrow(/is not valid UTF-8/);
    });

    test("plain conversion leaves scalars alone", () => {
        expect(toPlain(5)).toBe(5);
        expect(toPlain(null)).toBeNull();
        expect(fromPlain("plain")).toBe("plain");
        expect(fromPlain([{ a: "#geo(1,2)" }])).toEqual([{ a: GeoPoint.of(1, 2) }]);
        expect(prettyJson({ a: 1 })).toBe('{\n    "a": 1\n}\n');
    });
});

describe("indexes", () => {
    const item = { kind: ItemKind.INDEXES, name: "indexes", collection: "orders" };
    const plain = (...names: string[]) => names.map((fieldName) => ({ fieldName, unique: false, text: false }));

    test("encode sorts and deduplicates, pretty-printed like the other JSON items", () => {
        expect(encodeIndexes(plain("status", "customerId", "status"))).toBe('[\n    "customerId",\n    "status"\n]\n');
        expect(encodeIndexes([])).toBe("[]\n");
    });

    test("decode gives the sorted, deduplicated names and round-trips with encode", () => {
        expect(decodeIndexes(item, '["status","customerId","status"]')).toEqual(plain("customerId", "status"));
        expect(decodeIndexes(item, "[]")).toEqual([]);
        expect(decodeIndexes(item, encodeIndexes(plain("b", "a")))).toEqual(plain("a", "b"));
    });

    test.each(["{}", '[""]', '[" "]', "[1]", '["a", null]', '[["a"]]', '"status"', "null"])(
        "%s is refused like the jar refuses it",
        (text) => {
            expect(() => decodeIndexes(item, text)).toThrow(
                "collections/orders/indexes.json: must be a JSON array of field names",
            );
        },
    );

    test("a text index is its own index, written as an object after the ordinary one on that field", () => {
        const text = { fieldName: "title", unique: false, text: true };
        const encoded = encodeIndexes([text, ...plain("title"), text]);
        expect(encoded).toBe('[\n    "title",\n    {\n        "fieldName": "title",\n        "text": true\n    }\n]\n');
        expect(decodeIndexes(item, encoded)).toEqual([...plain("title"), text]);
        expect(decodeIndexes(item, '[{"fieldName":"title","text":false}]')).toEqual(plain("title"));
    });

    test('[{"fieldName":"a","text":"yes"}] is refused like the jar refuses it', () => {
        expect(() => decodeIndexes(item, '[{"fieldName":"a","text":"yes"}]')).toThrow(
            'collections/orders/indexes.json: must be a JSON array of field names or {"fieldName", "unique"} or {"fieldName", "text"} objects',
        );
    });

    test("a unique text index is refused saying the two cannot combine, like the jar", () => {
        expect(() => decodeIndexes(item, '[{"fieldName":"a","unique":true,"text":true}]')).toThrow(
            "collections/orders/indexes.json: a text index cannot be unique",
        );
    });

    test("invalid JSON is refused as such", () => {
        expect(() => decodeIndexes(item, '["a"')).toThrow(/indexes\.json: is not valid JSON/);
    });
});
