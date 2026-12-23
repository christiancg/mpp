type Schema = Readonly<Record<string, unknown>>;

function isObject(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function hasType(value: unknown, type: unknown): boolean {
    switch (type) {
        case "object":
            return isObject(value);
        case "array":
            return Array.isArray(value);
        case "integer":
            return Number.isInteger(value);
        case undefined:
            return true;
        default:
            return typeof value === type;
    }
}

function objectHolds(schema: Schema, value: Record<string, unknown>): boolean {
    const properties = (schema.properties ?? {}) as Record<string, Schema>;
    const required = (schema.required ?? []) as string[];
    const extra = schema.additionalProperties as Schema | boolean | undefined;
    const names = schema.propertyNames as Schema | undefined;
    const minimum = schema.minProperties as number | undefined;
    return (
        required.every((key) => key in value) &&
        (minimum === undefined || Object.keys(value).length >= minimum) &&
        Object.entries(value).every(([key, item]) => {
            if (names !== undefined && !holds(names, key)) {
                return false;
            }
            const own = properties[key];
            if (own !== undefined) {
                return holds(own, item);
            }
            return extra === undefined || extra === true ? true : extra !== false && holds(extra, item);
        })
    );
}

function arrayHolds(schema: Schema, value: unknown[]): boolean {
    const items = schema.items as Schema | undefined;
    const minimum = schema.minItems as number | undefined;
    const maximum = schema.maxItems as number | undefined;
    const unique =
        schema.uniqueItems !== true || new Set(value.map((item) => JSON.stringify(item))).size === value.length;
    return (
        unique &&
        (minimum === undefined || value.length >= minimum) &&
        (maximum === undefined || value.length <= maximum) &&
        (items === undefined || value.every((item) => holds(items, item)))
    );
}

function scalarHolds(schema: Schema, value: unknown): boolean {
    if (typeof value === "string") {
        const pattern = schema.pattern as string | undefined;
        const minimum = schema.minLength as number | undefined;
        return (
            (pattern === undefined || new RegExp(pattern).test(value)) &&
            (minimum === undefined || value.length >= minimum)
        );
    }
    if (typeof value === "number") {
        const minimum = schema.minimum as number | undefined;
        const above = schema.exclusiveMinimum as number | undefined;
        return (minimum === undefined || value >= minimum) && (above === undefined || value > above);
    }
    return true;
}

function combinatorsHold(schema: Schema, value: unknown): boolean {
    const oneOf = schema.oneOf as Schema[] | undefined;
    const anyOf = schema.anyOf as Schema[] | undefined;
    const not = schema.not as Schema | undefined;
    return (
        (oneOf === undefined || oneOf.filter((branch) => holds(branch, value)).length === 1) &&
        (anyOf === undefined || anyOf.some((branch) => holds(branch, value))) &&
        (not === undefined || !holds(not, value))
    );
}

export function holds(schema: Schema, value: unknown): boolean {
    if (!hasType(value, schema.type)) {
        return false;
    }
    const allowed = schema.enum as unknown[] | undefined;
    if (allowed !== undefined && !allowed.includes(value)) {
        return false;
    }
    if ("const" in schema && schema.const !== value) {
        return false;
    }
    if (isObject(value) && !objectHolds(schema, value)) {
        return false;
    }
    if (Array.isArray(value) && !arrayHolds(schema, value)) {
        return false;
    }
    return scalarHolds(schema, value) && combinatorsHold(schema, value);
}
