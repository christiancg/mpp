import { describe, expect, test } from "vitest";
import { explainText } from "../../src/core/explain.js";

describe("explainText", () => {
    test("shows the analysis, then the rows", () => {
        const text = explainText({ results: [{ _id: "a" }], analysis: { indexUsed: true, indexesUsed: ["status"] } });
        expect(JSON.parse(text)).toEqual({
            analysis: { indexUsed: true, indexesUsed: ["status"] },
            results: [{ _id: "a" }],
        });
        expect(text.indexOf("analysis")).toBeLessThan(text.indexOf("results"));
    });
});
