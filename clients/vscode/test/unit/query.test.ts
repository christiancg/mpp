import { GeoPoint } from "mpp-client";
import { describe, expect, test } from "vitest";
import { PipelineTextError, pipelineSteps } from "../../src/core/query.js";

describe("pipelineSteps", () => {
    test("reads a JSON array of steps, custom values included", () => {
        expect(
            pipelineSteps('[{"type": "GROUP_BY", "fieldName": "status"}, {"type": "FILTER", "at": "#geo(1,2)"}]'),
        ).toEqual([
            { type: "GROUP_BY", fieldName: "status" },
            { type: "FILTER", at: GeoPoint.of(1, 2) },
        ]);
        expect(pipelineSteps("[]")).toEqual([]);
    });

    test.each([
        ["[", "a pipeline is a JSON array of AGGREGATE steps: the text is not JSON"],
        ['{"type": "COUNT"}', "a pipeline is a JSON array of AGGREGATE steps: the text is not an array"],
        ["5", "a pipeline is a JSON array of AGGREGATE steps: the text is not an array"],
        ["[null]", "a pipeline is a JSON array of AGGREGATE steps: step 1 is not a JSON object"],
        ['[{"type": "COUNT"}, ["x"]]', "a pipeline is a JSON array of AGGREGATE steps: step 2 is not a JSON object"],
        ['[{"type": 3}]', 'a pipeline is a JSON array of AGGREGATE steps: step 1 has no "type"'],
    ])("%j is refused", (text, problem) => {
        const attempt = (): unknown => pipelineSteps(text);
        expect(attempt).toThrow(PipelineTextError);
        expect(attempt).toThrow(problem);
    });
});
