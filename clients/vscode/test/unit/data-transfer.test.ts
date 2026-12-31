import { GeoPoint, type Document } from "mpp-client";
import { describe, expect, test } from "vitest";
import {
    batchesOf,
    documentsIn,
    exportEnd,
    exportLines,
    exportStart,
    formatOf,
    IMPORT_BATCH,
    ImportFileError,
    type ExportFormat,
} from "../../src/core/data-transfer.js";

function exported(pages: readonly (readonly Document[])[], format: ExportFormat): string {
    let text = exportStart(format);
    let written = 0;
    for (const page of pages) {
        text += exportLines(page, format, written === 0);
        written += page.length;
    }
    return text + exportEnd(format, written === 0);
}

describe("reading an import file", () => {
    test("a JSON array, custom values parsed", () => {
        expect(documentsIn('[{"_id": "a", "at": "#geo(1,2)"}, {"n": 1}]', "orders.json")).toEqual([
            { _id: "a", at: GeoPoint.of(1, 2) },
            { n: 1 },
        ]);
        expect(documentsIn("  []", "orders.json")).toEqual([]);
    });

    test("JSON Lines with blank lines and CRLF, by extension or by content", () => {
        const text = '{"_id": "a"}\r\n\r\n{"_id": "b"}\n';
        expect(documentsIn(text, "orders.jsonl")).toEqual([{ _id: "a" }, { _id: "b" }]);
        expect(documentsIn(text, "ORDERS.NDJSON")).toEqual([{ _id: "a" }, { _id: "b" }]);
        expect(documentsIn(text, "orders.json")).toEqual([{ _id: "a" }, { _id: "b" }]);
        expect(documentsIn("", "orders.jsonl")).toEqual([]);
    });

    test("an array file named .jsonl is read line by line, so it is refused", () => {
        expect(() => documentsIn('[{"_id": "a"}]', "orders.jsonl")).toThrow("line 1 is not a JSON object");
    });

    test.each([
        ['[{"_id": "a"}, 3]', "orders.json", "element 2 is not a JSON object"],
        ['[{"_id": "a"', "orders.json", /^the file is not JSON/],
        ['{"_id": "a"}\n{"_id": \n', "orders.jsonl", /^line 2 is not JSON/],
        ['{"_id": "a"}\n[1]\n', "orders.jsonl", "line 2 is not a JSON object"],
        ['{"_id": 5}', "orders.jsonl", "line 1 has an _id that is not 1 to 64 letters, digits, _ and -"],
        ['[{"_id": "a b"}]', "orders.json", "element 1 has an _id that is not 1 to 64 letters, digits, _ and -"],
    ])("%j in %s is refused: %s", (text, name, problem) => {
        expect(() => documentsIn(text, name)).toThrow(problem);
        expect(() => documentsIn(text, name)).toThrow(ImportFileError);
    });
});

describe("batches", () => {
    test.each([0, 1, IMPORT_BATCH, IMPORT_BATCH + 1])("%i items", (count) => {
        const items = Array.from({ length: count }, (_, index) => index);
        const batches = batchesOf(items, IMPORT_BATCH);
        expect(batches.flat()).toEqual(items);
        expect(batches.every((batch) => batch.length > 0 && batch.length <= IMPORT_BATCH)).toBe(true);
        expect(batches).toHaveLength(Math.ceil(count / IMPORT_BATCH));
    });
});

describe("writing an export", () => {
    const pages = [[{ _id: "a", at: GeoPoint.of(1, 2) }], [{ _id: "b", tags: ["x"] }]];

    test.each(["orders.jsonl", "orders.ndjson", "orders.json"])("%s reads back as it was written", (name) => {
        const text = exported(pages, formatOf(name));
        expect(documentsIn(text, name)).toEqual(pages.flat());
    });

    test("JSON Lines is one document per line, JSON a readable array", () => {
        expect(exported(pages, "jsonl")).toBe('{"_id":"a","at":"#geo(1,2)"}\n{"_id":"b","tags":["x"]}\n');
        expect(exported([[{ _id: "a" }]], "json")).toBe('[\n    {\n        "_id": "a"\n    }\n]\n');
    });

    test("an empty collection is an empty array or an empty file", () => {
        expect(exported([], "json")).toBe("[\n]\n");
        expect(JSON.parse(exported([], "json"))).toEqual([]);
        expect(exported([[]], "jsonl")).toBe("");
    });
});
