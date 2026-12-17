import { describe, expect, test } from "vitest";
import { MidOps, Update } from "../../../src/index.js";

describe("Update", () => {
    test("is immutable: every call returns a new update", () => {
        const first = Update.set("status", "sold");
        const steps = [
            first,
            first.set("note", null),
            first.copy("oldPrice", "price"),
            first.increment("meta.views", 1),
            first.unset("reservedBy"),
        ];
        expect(new Set(steps).size).toBe(steps.length);
        expect(first.assignments).toEqual([{ kind: "value", field: "status", value: "sold" }]);
        expect(first.removals).toEqual([]);
        for (const step of steps) {
            expect([step, step.assignments, step.removals].every((part) => Object.isFrozen(part))).toBe(true);
        }
    });

    test("every method can start an update and keeps what came before", () => {
        const chained = Update.set("status", "sold")
            .copy("oldPrice", "price")
            .increment("meta.views", 2)
            .unset("reservedBy")
            .unset("meta.draft", "note");
        expect(chained.assignments).toEqual([
            ...Update.set("status", "sold").assignments,
            ...Update.copy("oldPrice", "price").assignments,
            ...Update.increment("meta.views", 2).assignments,
        ]);
        expect(chained.removals).toEqual(["reservedBy", "meta.draft", "note"]);
        expect(Update.unset("reservedBy").removals).toEqual(["reservedBy"]);
        expect(Update.copy("a", "b").assignments).toEqual([{ kind: "copy", field: "a", fromField: "b" }]);
    });

    test("increment is the sum of the field and the number", () => {
        expect(Update.increment("views", -3).assignments).toEqual(
            Update.set("views", MidOps.sum("views", -3)).assignments,
        );
        expect(() => Update.increment("views", "other" as unknown as number)).toThrow(TypeError);
    });

    test("only what MidOps builds is a computation; an object of the same shape is a value", () => {
        const lookalike = { kind: "script", source: "x" };
        expect(Update.set("a", lookalike).assignments).toEqual([{ kind: "value", field: "a", value: lookalike }]);
        for (const operation of [
            MidOps.min("a", 1),
            MidOps.abs("a"),
            MidOps.cast("a", "STRING"),
            MidOps.script("export default () => 1;"),
        ]) {
            expect(Update.set("a", operation).assignments).toEqual([{ kind: "operation", field: "a", operation }]);
        }
    });

    test("accepts null and refuses undefined, a literal operand, bad names and an empty change", () => {
        expect(Update.set("note", null).assignments).toEqual([{ kind: "value", field: "note", value: null }]);
        expect(() => Update.set("note", undefined)).toThrow(/'note' is undefined/);
        expect(() => Update.set("note", MidOps.literal("text"))).toThrow(TypeError);
        expect(() => Update.set(5 as unknown as string, 1)).toThrow(/field must be a string/);
        expect(() => Update.copy("a", undefined as unknown as string)).toThrow(/fromField must be a string/);
        expect(() => Update.unset(undefined as unknown as string)).toThrow(/field must be a string/);
        expect(() => Update.unset()).toThrow(RangeError);
        expect(() => Update.set("a", 1).unset()).toThrow(/at least one field/);
    });
});
