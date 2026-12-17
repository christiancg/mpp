import { isMidOperation } from "../internal/mid-operations.js";
import { sum } from "./mid-ops.js";
import { type FieldAssignment, Literal, requireText } from "./types.js";

export class Update {
    readonly assignments: readonly FieldAssignment[];
    readonly removals: readonly string[];

    private constructor(assignments: readonly FieldAssignment[], removals: readonly string[]) {
        this.assignments = Object.freeze([...assignments]);
        this.removals = Object.freeze([...removals]);
        Object.freeze(this);
    }

    static set(field: string, value: unknown): Update {
        return new Update([], []).set(field, value);
    }

    static copy(field: string, fromField: string): Update {
        return new Update([], []).copy(field, fromField);
    }

    static increment(field: string, by: number): Update {
        return new Update([], []).increment(field, by);
    }

    static unset(...fields: string[]): Update {
        return new Update([], []).unset(...fields);
    }

    set(field: string, value: unknown): Update {
        requireText(field, "field");
        if (value === undefined) {
            throw new TypeError(`the value of '${field}' is undefined; use null or unset`);
        }
        if (value instanceof Literal) {
            throw new TypeError(`MidOps.literal is an operand; pass the text of '${field}' as it is`);
        }
        return this.#assign(
            isMidOperation(value) ? { kind: "operation", field, operation: value } : { kind: "value", field, value },
        );
    }

    copy(field: string, fromField: string): Update {
        return this.#assign({
            kind: "copy",
            field: requireText(field, "field"),
            fromField: requireText(fromField, "fromField"),
        });
    }

    increment(field: string, by: number): Update {
        if (typeof by !== "number") {
            throw new TypeError("by must be a number");
        }
        return this.set(field, sum(field, by));
    }

    unset(...fields: string[]): Update {
        if (fields.length === 0) {
            throw new RangeError("unset needs at least one field");
        }
        return new Update(this.assignments, [...this.removals, ...fields.map((field) => requireText(field, "field"))]);
    }

    #assign(assignment: FieldAssignment): Update {
        return new Update([...this.assignments, Object.freeze(assignment)], this.removals);
    }
}
