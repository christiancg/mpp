import { FieldOperator, requireText, TextMatch, type Filter } from "./types.js";

export interface TextOptions {
    readonly match?: TextMatch;
    readonly prefix?: boolean;
}

export class FieldCondition {
    readonly field: string;

    constructor(field: string) {
        this.field = requireText(field, "field");
        Object.freeze(this);
    }

    eq(value: unknown): Filter {
        return this.#of(FieldOperator.EQUALS, value);
    }

    ne(value: unknown): Filter {
        return this.#of(FieldOperator.NOT_EQUALS, value);
    }

    gt(value: unknown): Filter {
        return this.#of(FieldOperator.GREATER_THAN, value);
    }

    gte(value: unknown): Filter {
        return this.#of(FieldOperator.GREATER_THAN_EQUALS, value);
    }

    lt(value: unknown): Filter {
        return this.#of(FieldOperator.SMALLER_THAN, value);
    }

    lte(value: unknown): Filter {
        return this.#of(FieldOperator.SMALLER_THAN_EQUALS, value);
    }

    in(...values: unknown[]): Filter {
        return this.#of(FieldOperator.IN, Object.freeze([...values]));
    }

    notIn(...values: unknown[]): Filter {
        return this.#of(FieldOperator.NOT_IN, Object.freeze([...values]));
    }

    contains(value: unknown): Filter {
        return this.#of(FieldOperator.CONTAINS, value);
    }

    regex(pattern: string | RegExp, flags?: string): Filter {
        if (pattern instanceof RegExp) {
            if (flags !== undefined) {
                throw new TypeError(`REGEX on '${this.field}' takes its flags from the RegExp`);
            }
            return this.#regex(pattern.source, regExpFlags(pattern, this.field));
        }
        const source = requireText(pattern, "pattern");
        return this.#regex(source, flags === undefined ? "" : requireText(flags, "flags"));
    }

    text(query: string, options: TextOptions = {}): Filter {
        const value = requireText(query, "query");
        const { match, prefix } = options;
        if (match !== undefined && !Object.values(TextMatch).includes(match)) {
            throw new TypeError(`match must be TextMatch.ALL, TextMatch.ANY or TextMatch.PHRASE, got ${match}`);
        }
        if (prefix !== undefined && typeof prefix !== "boolean") {
            throw new TypeError("prefix must be a boolean");
        }
        return Object.freeze({
            kind: "field",
            operator: FieldOperator.TEXT,
            field: this.field,
            value,
            ...(match === undefined ? {} : { match }),
            ...(prefix === undefined ? {} : { prefix }),
        });
    }

    #regex(source: string, flags: string): Filter {
        return Object.freeze({
            kind: "field",
            operator: FieldOperator.REGEX,
            field: this.field,
            value: source,
            ...(flags === "" ? {} : { flags }),
        });
    }

    #of(operator: FieldOperator, value: unknown): Filter {
        if (value === undefined) {
            throw new TypeError(`${operator} on '${this.field}' needs a value; use null to match a missing field`);
        }
        return Object.freeze({ kind: "field", operator, field: this.field, value });
    }
}

function regExpFlags(pattern: RegExp, field: string): string {
    const refused = pattern.flags.replace(/[imsu]/g, "");
    if (refused !== "") {
        throw new TypeError(
            `REGEX on '${field}' accepts only the i, m and s flags (Unicode mode is always on), got ${refused}`,
        );
    }
    return pattern.flags.replace(/u/g, "");
}
