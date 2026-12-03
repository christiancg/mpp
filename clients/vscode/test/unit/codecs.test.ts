import { GeoPoint, LocalDateTime } from "mpp-client";
import { describe, expect, test } from "vitest";
import {
    bytesOf,
    CodecError,
    decodeDefinition,
    decodeDocument,
    decodeSchema,
    encodeDefinition,
    encodeDocument,
    fromPlain,
    isDefinitionKind,
    prettyJson,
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

    test("a missing name is taken from the file name", () => {
        const decoded = decodeDefinition(
            "mount",
            { kind: ItemKind.MOUNT, name: "site" },
            '{"pathPrefix":"/","folder":"/www"}',
        );
        expect(decoded).toEqual({ name: "site", pathPrefix: "/", folder: "/www" });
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
        ).toThrow(/"match" must be a object/);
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
