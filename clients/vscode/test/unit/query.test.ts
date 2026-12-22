import { GeoPoint } from "mpp-client";
import { describe, expect, test } from "vitest";
import { PipelineTextError, pipelineArguments, queryArguments } from "../../src/core/query.js";

describe("pipelineArguments", () => {
    test("reads a JSON array of steps for the collection, custom values included", () => {
        expect(
            pipelineArguments("orders", '[{"type": "GROUP_BY", "fieldName": "status"}, {"at": "#geo(1,2)"}]'),
        ).toEqual({
            collection: "orders",
            pipeline: [{ type: "GROUP_BY", fieldName: "status" }, { at: GeoPoint.of(1, 2) }],
        });
        expect(pipelineArguments("orders", "[]")).toEqual({ collection: "orders", pipeline: [] });
    });

    test.each([
        ["[", "a pipeline is a JSON array of AGGREGATE steps: the text is not JSON"],
        ['{"type": "COUNT"}', "a pipeline is a JSON array of AGGREGATE steps: the text is not an array"],
        ["5", "a pipeline is a JSON array of AGGREGATE steps: the text is not an array"],
    ])("%j is refused", (text, problem) => {
        const attempt = (): unknown => pipelineArguments("orders", text);
        expect(attempt).toThrow(PipelineTextError);
        expect(attempt).toThrow(problem);
    });
});

describe("queryArguments", () => {
    test("still reads a query file", () => {
        expect(queryArguments('{"collection": "orders"}')).toEqual({ collection: "orders", pipeline: [] });
        expect(() => queryArguments("[")).toThrow("the text is not JSON");
    });
});
