import { GeoPoint } from "mpp-client";
import { describe, expect, test } from "vitest";
import { ACTIVITY_LIMIT, runDescription, runDetails, runFailed, runLabel, runRowOf } from "../../src/core/activity.js";
import { ItemKind } from "../../src/core/layout.js";
import { QueryFileError, queryFile } from "../../src/core/query.js";
import { describeValue, formatProbeResult, formatScriptResult, languageOf } from "../../src/core/results.js";
import { templateFor } from "../../src/core/templates.js";

describe("results", () => {
    test("a script result with logs, truncation and a run id", () => {
        const text = formatScriptResult(
            "shop: getOrder",
            { value: { total: 3, at: GeoPoint.of(1, 2) }, logs: ["one"], logsTruncated: true, runId: "r1" },
            12,
        );
        expect(text).toBe(
            'shop: getOrder (12 ms, run r1)\nvalue:\n{\n  "total": 3,\n  "at": "#geo(1,2)"\n}\nlogs:\n  one\n  (logs truncated by the server)',
        );
    });

    test("a script result without logs or run id, and odd values", () => {
        expect(formatScriptResult("t", { value: undefined, logs: [], logsTruncated: false, runId: undefined }, 1)).toBe(
            "t (1 ms)\nvalue:\nundefined",
        );
        expect(describeValue("x")).toBe('"x"');
    });

    test("languages by media type", () => {
        expect(languageOf("application/json; charset=utf-8")).toBe("json");
        expect(languageOf("text/html")).toBe("html");
        expect(languageOf("image/svg+xml")).toBe("xml");
        expect(languageOf("text/css")).toBe("css");
        expect(languageOf("text/javascript")).toBe("javascript");
        expect(languageOf("text/markdown")).toBe("markdown");
        expect(languageOf(undefined)).toBe("plaintext");
    });

    test("an HTTP response", () => {
        const body = new TextEncoder().encode("hi");
        expect(
            formatProbeResult("GET", "http://h/x", {
                status: 200,
                statusText: "OK",
                headers: { a: ["1"], "set-cookie": ["sid=abc; Expires=Mon, 14 Dec 2026 10:00:00 GMT", "theme=dark"] },
                body,
                truncated: false,
                durationMs: 3,
            }),
        ).toBe(
            "GET http://h/x\n200 OK (3 ms)\na: 1\nset-cookie: sid=abc; Expires=Mon, 14 Dec 2026 10:00:00 GMT\n" +
                "set-cookie: theme=dark\n\nhi",
        );
        expect(
            formatProbeResult("GET", "u", {
                status: 200,
                statusText: "OK",
                headers: {},
                body,
                truncated: true,
                durationMs: 3,
            }),
        ).toContain("(body truncated to 2 bytes)");
    });
});

describe("templates", () => {
    test.each([
        [{ kind: ItemKind.PROCEDURE, name: "p" }, 'import db from "db";'],
        [{ kind: ItemKind.ENTRYPOINT, name: "e" }, '"path": "/e"'],
        [{ kind: ItemKind.MIDDLEWARE, name: "m" }, '"phase": "INGRESS"'],
        [{ kind: ItemKind.STATIC_MOUNT, name: "s" }, '"pathPrefix": "/"'],
        [{ kind: ItemKind.SCHEDULE, name: "s" }, '"intervalMs": 60000'],
        [{ kind: ItemKind.TRIGGER, name: "t", collection: "c" }, '"events"'],
        [{ kind: ItemKind.SCHEMA, name: "schema", collection: "c" }, '"type": "object"'],
        [{ kind: ItemKind.DOCUMENT, name: "d", collection: "c" }, '"_id": "d"'],
    ])("%o", (item, expected) => {
        expect(templateFor(item, "proc")).toContain(expected);
    });
});

describe("activity rows", () => {
    test("a failed trigger run", () => {
        const row = runRowOf({
            runId: "r1",
            kind: "TRIGGER",
            name: "audit",
            outcome: "ERROR",
            startedAt: new Date(2026, 0, 2, 3, 4, 5).getTime(),
            durationMs: 12,
            collection: "orders",
            event: "CREATED",
            username: "alice",
            errorName: "TypeError",
            errorMessage: "x is undefined",
            stack: ["at line 1", 5],
            logs: ["hello"],
        });
        expect(runLabel(row)).toBe("TRIGGER audit");
        expect(runDescription(row)).toBe("ERROR · 12 ms · 03:04:05");
        expect(runFailed(row)).toBe(true);
        expect(runDetails(row)).toBe(
            "TRIGGER audit (ERROR · 12 ms · 03:04:05) r1\ncollection orders\nevent CREATED\nuser alice\nTypeError: x is undefined\nat line 1\nlogs:\n  hello",
        );
    });

    test("a sparse row falls back sensibly", () => {
        const row = runRowOf({ _id: "x", procedureName: "p", errorMessage: "boom" });
        expect(row).toMatchObject({
            runId: "x",
            kind: "RUN",
            name: "p",
            outcome: "unknown",
            startedAt: 0,
            stack: [],
            logs: [],
        });
        expect(runDescription(row)).toBe("unknown · 0 ms");
        expect(runDetails(row)).toContain("Error: boom");
        const empty = runRowOf({});
        expect(empty.runId).toBe("");
        expect(empty.name).toBe("");
        expect(runFailed(empty)).toBe(false);
        expect(ACTIVITY_LIMIT).toBe(100);
    });
});

describe("query files", () => {
    test("a query becomes the collection and its steps, custom values parsed", () => {
        const file = queryFile(
            '{"collection":"orders","pipeline":[{"type":"FILTER","operator":{"value":"#geo(1,2)"}}]}',
        );
        expect(file.collection).toBe("orders");
        expect(file.pipeline).toEqual([{ type: "FILTER", operator: { value: GeoPoint.of(1, 2) } }]);
        expect(queryFile('{"collection":"orders"}').pipeline).toEqual([]);
    });

    test.each([
        ["{", /not JSON/],
        ["[]", /not a JSON object/],
        ['{"pipeline":[]}', /"collection" is missing/],
        ['{"collection":"c","steps":[]}', /<AGGREGATE steps>.*: unknown "steps"$/],
        ['{"colection":"c","pipeline":[],"limit":1}', /unknown "colection", "limit"$/],
        ['{"collection":"c","Pipeline":[]}', /unknown "Pipeline"$/],
        ['{"collection":"c","pipeline":{}}', /"pipeline" must be an array/],
        ['{"collection":"c","pipeline":[3]}', /step 1 is not a JSON object/],
        ['{"collection":"c","pipeline":[{"type":"COUNT"},{"field":"a"}]}', /step 2 has no "type"/],
    ])("%s is refused", (text, problem) => {
        expect(() => queryFile(text)).toThrow(problem);
        expect(() => queryFile(text)).toThrow(QueryFileError);
    });
});
