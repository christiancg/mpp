import { describe, expect, test } from "vitest";
import { decodeDefinition, encodeDefinition } from "../../src/core/codecs.js";
import { ItemKind } from "../../src/core/layout.js";

const TRIGGER = { kind: ItemKind.TRIGGER, name: "notify", collection: "orders" };
const MIDDLEWARE = { kind: ItemKind.MIDDLEWARE, name: "adminOnly" };

describe("trigger timeoutMs", () => {
    test("is written after allowCascade and read back", () => {
        const listed = {
            name: "notify",
            procedureName: "sendReceipt",
            events: ["CREATED"],
            timing: "after",
            mode: "document",
            allowCascade: false,
            timeoutMs: 15000,
            enabled: true,
            version: 2,
            definer: "alice",
        };
        const text = encodeDefinition("trigger", listed);
        expect(text).toBe(
            '{\n    "name": "notify",\n    "procedureName": "sendReceipt",\n    "events": [\n        "CREATED"\n    ],\n    "timing": "after",\n    "mode": "document",\n    "allowCascade": false,\n    "timeoutMs": 15000,\n    "enabled": true\n}\n',
        );
        const decoded = decodeDefinition("trigger", TRIGGER, text);
        expect(decoded.timeoutMs).toBe(15000);
        expect(encodeDefinition("trigger", decoded as never)).toBe(text);
    });

    test("is left out when the trigger has none", () => {
        const text = encodeDefinition("trigger", { name: "notify", procedureName: "p", events: ["CREATED"] });
        expect(text).not.toContain("timeoutMs");
    });

    test("must be a number", () => {
        expect(() =>
            decodeDefinition("trigger", TRIGGER, '{"procedureName":"p","events":["CREATED"],"timeoutMs":"5s"}'),
        ).toThrow(/"timeoutMs" must be a number/);
    });
});

describe("middleware targets", () => {
    test("travel in the match and in an exclude rule", () => {
        const match = {
            targets: ["FILE"],
            pathPrefix: "/admin",
            exclude: [{ targets: ["FILE", "UNROUTED"], pathPrefix: "/admin/public" }],
        };
        const text = encodeDefinition("middleware", {
            name: "adminOnly",
            phase: "INGRESS",
            match,
            procedureName: "requireSession",
            version: 1,
        });
        const decoded = decodeDefinition("middleware", MIDDLEWARE, text);
        expect(decoded.match).toEqual(match);
        expect(encodeDefinition("middleware", decoded as never)).toBe(text);
    });
});
