import { describe, expect, it } from "vitest";
import { ItemKind } from "../../src/core/layout.js";
import {
    procedureNameOf,
    procedureReferences,
    referenceAt,
    REFERENCES_A_PROCEDURE,
} from "../../src/core/procedure-references.js";

const TRIGGER = '{\n    "name": "guard",\n    "procedureName": "require_total",\n    "events": ["CREATED"]\n}';

describe("procedure references", () => {
    it("finds the procedureName value and its exact span", () => {
        const [reference] = procedureReferences(TRIGGER);
        expect(reference?.name).toBe("require_total");
        expect(TRIGGER.slice(reference?.start, reference?.end)).toBe("require_total");
    });

    it("accepts any spacing around the colon and finds every occurrence", () => {
        const text = '[{"procedureName":"a-1"}, {"procedureName" :\t "b_2"}]';
        expect(procedureReferences(text).map((reference) => reference.name)).toEqual(["a-1", "b_2"]);
    });

    it("ignores values that cannot name a procedure", () => {
        const text = '{"procedureName": "", "procedureName": "has space", "procedureName": 3, "procedure": "x"}';
        expect(procedureReferences(text)).toEqual([]);
    });

    it("does not reach across a line break or an escaped quote", () => {
        expect(procedureReferences('{"procedureName": "a\n"}')).toEqual([]);
        expect(procedureReferences('{"procedureName": "a\\"b"}')).toEqual([]);
    });

    it("answers the reference under an offset, both ends included", () => {
        const reference = procedureReferences(TRIGGER)[0];
        expect(reference).toBeDefined();
        const { start, end } = reference ?? { start: 0, end: 0 };
        expect(referenceAt(TRIGGER, start)?.name).toBe("require_total");
        expect(referenceAt(TRIGGER, end)?.name).toBe("require_total");
        expect(referenceAt(TRIGGER, start - 2)).toBeUndefined();
        expect(referenceAt(TRIGGER, 0)).toBeUndefined();
    });

    it("reads the procedure a definition names", () => {
        expect(procedureNameOf({ procedureName: "calc" })).toBe("calc");
        expect(procedureNameOf({ procedureName: "not a name" })).toBeUndefined();
        expect(procedureNameOf({ procedureName: 7 })).toBeUndefined();
        expect(procedureNameOf({})).toBeUndefined();
        expect(procedureNameOf(undefined)).toBeUndefined();
    });

    it("covers exactly the kinds that point at a procedure", () => {
        expect([...REFERENCES_A_PROCEDURE].sort()).toEqual(
            [ItemKind.ENTRYPOINT, ItemKind.MIDDLEWARE, ItemKind.SCHEDULE, ItemKind.TRIGGER].sort(),
        );
        expect(REFERENCES_A_PROCEDURE.has(ItemKind.PROCEDURE)).toBe(false);
    });
});
