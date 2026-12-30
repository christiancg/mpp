import { GeoPoint, LocalDateTime, Query, Vector, type Document } from "mpp-client";
import { describe, expect, test } from "vitest";
import type { BrowseForm, Condition, ConditionOperator } from "../../src/core/browser-messages.js";
import {
    browserRequestOf,
    BrowseInputError,
    cellText,
    checkedPageSize,
    columnsOf,
    filterOf,
    filtered,
    idOf,
    MAX_CELL,
    MAX_COLUMNS,
    pageOf,
    pageReplyOf,
    fieldsOf,
    pipelineReplyOf,
    queryOf,
    requiredFilterOf,
    tableOf,
    valueOf,
} from "../../src/core/document-query.js";

function form(conditions: Condition[], overrides: Partial<BrowseForm> = {}): BrowseForm {
    return { conditions, match: "all", sort: undefined, pageSize: 50, ...overrides };
}

function condition(field: string, operator: ConditionOperator, value: string): Condition {
    return { field, operator, value };
}

function base(): Query<Document> {
    return new Query<Document>({} as never);
}

describe("valueOf", () => {
    test.each([
        ["5", 5],
        ["-2.5", -2.5],
        ["true", true],
        ["false", false],
        ["null", null],
        ['"5"', "5"],
        ["[1, 2]", [1, 2]],
        ['{"a": 1}', { a: 1 }],
        ["shipped", "shipped"],
        ["two words", "two words"],
        ["", ""],
    ])("reads %j as %j", (text, expected) => {
        expect(valueOf(text)).toEqual(expected);
    });

    test("reads the mirror's custom value spelling", () => {
        expect(valueOf('"#geo(1,2)"')).toEqual(GeoPoint.of(1, 2));
        expect(valueOf("#geo(1,2)")).toEqual(GeoPoint.of(1, 2));
    });
});

describe("filterOf", () => {
    test.each([
        ["=", "EQUALS", "5", 5],
        ["!=", "NOT_EQUALS", "5", 5],
        [">", "GREATER_THAN", "5", 5],
        [">=", "GREATER_THAN_EQUALS", "5", 5],
        ["<", "SMALLER_THAN", "5", 5],
        ["<=", "SMALLER_THAN_EQUALS", "5", 5],
        ["in", "IN", "a, b ,3", ["a", "b", 3]],
        ["not in", "NOT_IN", "[1, 2]", [1, 2]],
        ["contains", "CONTAINS", "red", "red"],
        ["regex", "REGEX", "^o[0-9]+$", "^o[0-9]+$"],
        ["text", "TEXT", "quick fox", "quick fox"],
    ] as const)("%s builds a %s filter", (operator, wire, text, value) => {
        expect(filterOf(form([condition(" total ", operator, text)]))).toEqual({
            kind: "field",
            operator: wire,
            field: "total",
            value,
        });
    });

    test("no condition, or only blank rows, filter nothing", () => {
        expect(filterOf(form([]))).toBeUndefined();
        expect(filterOf(form([condition(" ", "=", " ")]))).toBeUndefined();
    });

    test("several conditions are joined by AND for all and OR for any, skipping blank rows", () => {
        const conditions = [condition("a", "=", "1"), condition("", "=", ""), condition("b", "=", "2")];
        expect(filterOf(form(conditions))).toMatchObject({ kind: "conjunction", conjunction: "AND" });
        const any = filterOf(form(conditions, { match: "any" }));
        expect(any).toMatchObject({ kind: "conjunction", conjunction: "OR" });
        expect(any).toHaveProperty("operands.length", 2);
    });

    test.each([
        [condition("", "=", "5"), "condition 1 (): the field is empty"],
        [condition("tags", "in", " , "), "condition 1 (tags): in needs comma-separated values"],
        [condition("tags", "not in", ""), "condition 1 (tags): not in needs comma-separated values"],
        [condition("name", "regex", ""), "condition 1 (name): regex needs a pattern"],
        [condition("name", "regex", "(open"), "condition 1 (name): Invalid regular expression"],
        [condition("body", "text", " "), "condition 1 (body): text needs words to search for"],
    ])("%j is refused", (bad, message) => {
        const attempt = (): unknown => filterOf(form([bad]));
        expect(attempt).toThrow(BrowseInputError);
        expect(attempt).toThrow(message);
    });

    test("bulk actions need a condition", () => {
        expect(() => requiredFilterOf(form([]), "Delete Matching")).toThrow(
            "Delete Matching needs at least one condition",
        );
        expect(requiredFilterOf(form([condition("a", "=", "1")]), "x")).toMatchObject({ field: "a" });
    });
});

describe("queryOf", () => {
    test("filters, sorts, skips and asks one row more than the page size", () => {
        const query = queryOf(
            base(),
            form([condition("status", "=", "open")], { sort: { field: "total", order: "DESC" }, pageSize: 10 }),
            20,
        );
        expect(query.steps).toEqual([
            { type: "FILTER", filter: { kind: "field", operator: "EQUALS", field: "status", value: "open" } },
            { type: "SORT", field: "total", ascending: false },
            { type: "SKIP", skip: 20 },
            { type: "LIMIT", limit: 11 },
        ]);
    });

    test("no filter, an ascending sort, no skip on the first page, and a blank sort field is ignored", () => {
        expect(queryOf(base(), form([], { sort: { field: "_id", order: "ASC" } }), 0).steps).toEqual([
            { type: "SORT", field: "_id", ascending: true },
            { type: "LIMIT", limit: 51 },
        ]);
        expect(queryOf(base(), form([], { sort: { field: " ", order: "ASC" } }), 0).steps).toEqual([
            { type: "LIMIT", limit: 51 },
        ]);
    });

    test("filtered adds only the filter", () => {
        expect(filtered(base(), form([])).steps).toEqual([]);
        expect(filtered(base(), form([condition("a", "=", "1")])).steps).toHaveLength(1);
    });

    test.each([0, -1, 1.5, 1001, Number.NaN])("a page size of %d is refused", (pageSize) => {
        expect(() => checkedPageSize(pageSize)).toThrow("the page size is a whole number from 1 to 1000");
    });

    test("page sizes from 1 to 1000 are taken", () => {
        expect(checkedPageSize(1)).toBe(1);
        expect(checkedPageSize(1000)).toBe(1000);
    });
});

describe("pages and tables", () => {
    test("pageOf cuts the extra row and says whether there are more", () => {
        expect(pageOf([1, 2, 3], 2)).toEqual({ rows: [1, 2], hasMore: true });
        expect(pageOf([1, 2], 2)).toEqual({ rows: [1, 2], hasMore: false });
        expect(pageOf([], 2)).toEqual({ rows: [], hasMore: false });
    });

    test("columnsOf puts _id first, keeps the first-seen order and stops at the cap", () => {
        expect(columnsOf([{ b: 1, _id: "x" }, { a: 2 }, { b: 3, c: 4 }])).toEqual(["_id", "b", "a", "c"]);
        expect(columnsOf([{ b: 1 }])).toEqual(["b"]);
        const wide = Object.fromEntries(Array.from({ length: 50 }, (_, index) => [`f${index}`, index]));
        expect(columnsOf([wide])).toHaveLength(MAX_COLUMNS);
    });

    test("cellText writes strings bare, the rest as JSON, custom values in the mirror spelling", () => {
        expect(cellText(undefined)).toBe("");
        expect(cellText("text")).toBe("text");
        expect(cellText(5)).toBe("5");
        expect(cellText(null)).toBe("null");
        expect(cellText(false)).toBe("false");
        expect(cellText({ a: [1, "b"] })).toBe('{"a":[1,"b"]}');
        expect(cellText(GeoPoint.of(1, 2))).toBe("#geo(1,2)");
        expect(cellText(Vector.of(1, 2))).toMatch(/^#vector\(/);
        expect(cellText(LocalDateTime.parse("2026-01-02T03:04:05"))).toMatch(/^#datetime\(2026-01-02/);
    });

    test("cellText cuts long values", () => {
        const cut = cellText("x".repeat(500));
        expect(cut).toHaveLength(MAX_CELL);
        expect(cut.endsWith("…")).toBe(true);
    });

    test("idOf and tableOf", () => {
        expect(idOf({ _id: "o1" })).toBe("o1");
        expect(idOf({ _id: 5 })).toBe("5");
        expect(idOf({})).toBe("null");
        expect(tableOf([{ _id: "o1", total: 3 }, { _id: "o2" }])).toEqual({
            columns: ["_id", "total"],
            ids: ["o1", "o2"],
            cells: [
                ["o1", "3"],
                ["o2", ""],
            ],
        });
    });

    test("pageReplyOf answers the page, its JSON and the counts", () => {
        const reply = pageReplyOf([{ _id: "a" }, { _id: "b" }, { _id: "c" }], {
            skip: 4,
            pageSize: 2,
            matching: 9,
            durationMs: 7,
        });
        expect(reply).toMatchObject({ kind: "page", skip: 4, pageSize: 2, hasMore: true, matching: 9, durationMs: 7 });
        expect(reply.table.ids).toEqual(["a", "b"]);
        expect(JSON.parse(reply.json)).toEqual([{ _id: "a" }, { _id: "b" }]);
        expect(reply.notice).toBeUndefined();
        expect(pageReplyOf([], { skip: 0, pageSize: 2, matching: 0, durationMs: 1, notice: "deleted a" }).notice).toBe(
            "deleted a",
        );
    });

    test("pipelineReplyOf shows rows of documents as a table and anything else as JSON", () => {
        expect(pipelineReplyOf([{ status: "open", count: 2 }], 3)).toMatchObject({
            kind: "pipeline",
            table: { columns: ["status", "count"] },
            durationMs: 3,
        });
        expect(pipelineReplyOf([1, 2], 3).table).toBeUndefined();
        expect(pipelineReplyOf(42, 3)).toMatchObject({ table: undefined, json: "42\n" });
    });
});

describe("fieldsOf", () => {
    test("reads a JSON object of the fields to set, custom values included", () => {
        expect(fieldsOf('{"status": "shipped", "at": "#geo(1,2)"}')).toEqual({
            status: "shipped",
            at: GeoPoint.of(1, 2),
        });
    });

    test.each([
        ["shipped", "the fields are not JSON"],
        ["[1]", "the fields to set are a JSON object"],
        ["{}", "the fields to set are a JSON object"],
        ['{"_id": "x"}', "the fields to set can't include _id"],
    ])("%j is refused", (text, message) => {
        expect(() => fieldsOf(text)).toThrow(message);
    });
});

describe("browserRequestOf", () => {
    const browse = {
        kind: "browse",
        conditions: [{ field: "a", operator: "=", value: "1" }],
        match: "any",
        sort: { field: "_id", order: "DESC" },
        pageSize: 10,
        skip: -3,
    };

    test("reads every request kind", () => {
        expect(browserRequestOf(browse)).toEqual({ ...browse, skip: 0 });
        expect(browserRequestOf({ ...browse, match: "x", sort: null, skip: 4 })).toMatchObject({
            match: "all",
            sort: undefined,
            skip: 4,
        });
        expect(browserRequestOf({ ...browse, sort: { field: "a", order: "x" } })).toMatchObject({
            sort: { field: "a", order: "ASC" },
        });
        expect(browserRequestOf({ kind: "pipeline", text: "[]" })).toEqual({ kind: "pipeline", text: "[]" });
        expect(browserRequestOf({ kind: "delete", id: "o1" })).toEqual({ kind: "delete", id: "o1" });
        expect(browserRequestOf({ ...browse, kind: "updateMatching", fields: "{}" })).toMatchObject({
            kind: "updateMatching",
            fields: "{}",
        });
        expect(browserRequestOf({ ...browse, kind: "deleteMatching" })).toMatchObject({ fields: "" });
    });

    test("reads the explain, live, new document and export requests", () => {
        const form = { conditions: browse.conditions, match: "any", sort: browse.sort, pageSize: 10 };
        expect(browserRequestOf({ ...browse, kind: "explain", pipeline: "[]" })).toEqual({
            kind: "explain",
            ...form,
            pipeline: "[]",
        });
        expect(browserRequestOf({ ...browse, kind: "explain", pipeline: 3 })).toMatchObject({ pipeline: undefined });
        expect(browserRequestOf({ ...browse, kind: "live", on: true })).toEqual({ kind: "live", ...form, on: true });
        expect(browserRequestOf({ ...browse, kind: "live", on: "yes" })).toMatchObject({ on: false });
        expect(browserRequestOf({ ...browse, kind: "newDocument" })).toEqual({ kind: "newDocument", ...form });
        expect(browserRequestOf({ ...browse, kind: "export" })).toEqual({ kind: "export", ...form });
        expect(() => browserRequestOf({ kind: "export" })).toThrow("the message has no conditions");
    });

    test.each([
        [null, "a request is an object"],
        [{ kind: "drop" }, "unknown request drop"],
        [{ kind: 3 }, "unknown request number"],
        [{ kind: "open" }, "the message has no id"],
        [{ ...browse, conditions: "x" }, "the message has no conditions"],
        [{ ...browse, conditions: [1] }, "a condition is an object"],
        [{ ...browse, conditions: [{ field: "a", operator: "~", value: "" }] }, "unknown operator ~"],
        [{ ...browse, pageSize: "5" }, "the message has no pageSize"],
    ])("%j is refused", (message, problem) => {
        expect(() => browserRequestOf(message)).toThrow(problem);
    });
});
