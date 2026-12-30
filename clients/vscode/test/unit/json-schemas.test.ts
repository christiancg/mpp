import {
    DataPermission,
    EntrypointMethod,
    GlobalPermission,
    MiddlewarePhase,
    MiddlewareTarget,
    ScriptPermission,
    TriggerEvent,
    TriggerMode,
    TriggerTiming,
} from "mpp-client";
import { describe, expect, test } from "vitest";
import { definitionFields, type DefinitionKind, ResourceFileKind, resourceFields } from "../../src/core/codecs.js";
import {
    allSchemas,
    COLLECTION_SCHEMA,
    docOf,
    GUIDED_KINDS,
    type JsonSchema,
    MIRROR_SCHEMA_GLOBS,
    schemaFileOf,
    schemaFor,
} from "../../src/core/json-schemas.js";
import { PERMISSION_KEYS } from "../../src/core/permissions.js";
import { holds } from "./support/schema-check.js";

const DEFINITIONS: readonly DefinitionKind[] = ["entrypoint", "middleware", "staticMount", "schedule", "trigger"];

type Properties = Record<string, JsonSchema>;

function propertiesOf(schema: JsonSchema): Properties {
    return schema.properties as Properties;
}

function defined<T>(value: T | undefined, what: string): T {
    if (value === undefined) {
        throw new Error(`${what} is missing`);
    }
    return value;
}

function at(schema: JsonSchema, ...path: string[]): JsonSchema {
    return path.reduce<JsonSchema>((node, key) => defined(propertiesOf(node)[key], key), schema);
}

function enumOf(schema: JsonSchema): unknown {
    return schema.enum ?? (schema.items as JsonSchema | undefined)?.enum;
}

describe("the definition schemas", () => {
    test.each(DEFINITIONS)(
        "a %s schema has exactly the codec's fields, in order, its required ones and no others",
        (kind) => {
            const schema = schemaFor(kind);
            const specs = definitionFields(kind);
            expect(Object.keys(propertiesOf(schema))).toEqual(specs.map((spec) => spec.key));
            expect(schema.required).toEqual(specs.filter((spec) => spec.required === true).map((spec) => spec.key));
            expect(schema.additionalProperties).toBe(false);
            expect(schema.title).toBe(`MPP ${kind}`);
        },
    );

    test("every closed value list is the client's enum", () => {
        expect(enumOf(at(schemaFor("entrypoint"), "method"))).toEqual(Object.values(EntrypointMethod));
        expect(enumOf(at(schemaFor("middleware"), "phase"))).toEqual(Object.values(MiddlewarePhase));
        expect(enumOf(at(schemaFor("middleware"), "match", "methods"))).toEqual(Object.values(EntrypointMethod));
        expect(enumOf(at(schemaFor("middleware"), "match", "targets"))).toEqual(Object.values(MiddlewareTarget));
        expect(enumOf(at(schemaFor("trigger"), "events"))).toEqual(Object.values(TriggerEvent));
        expect(enumOf(at(schemaFor("trigger"), "timing"))).toEqual(Object.values(TriggerTiming));
        expect(enumOf(at(schemaFor("trigger"), "mode"))).toEqual(Object.values(TriggerMode));
        expect(enumOf(at(schemaFor("permissions"), "globalPermissions"))).toEqual(Object.values(GlobalPermission));
        const grants = (key: string): unknown =>
            (at(schemaFor("permissions"), key).additionalProperties as JsonSchema).enum;
        expect(grants("projectPermissions")).toEqual(Object.values(DataPermission));
        expect(grants("collectionPermissions")).toEqual(Object.values(DataPermission));
        expect(grants("scriptPermissions")).toEqual(Object.values(ScriptPermission));
    });

    test.each(DEFINITIONS)("every %s field has hover text", (kind) => {
        for (const spec of definitionFields(kind)) {
            expect(at(schemaFor(kind), spec.key).description, spec.key).toEqual(expect.any(String));
        }
    });

    test("every match criterion, index field, resource field and permission key has hover text", () => {
        for (const key of ["methods", "pathPrefix", "entrypoints", "targets", "exclude"]) {
            expect(docOf("match", key), key).toEqual(expect.any(String));
        }
        for (const key of ["field", "unique", "text"]) {
            expect(docOf("indexes", key), key).toEqual(expect.any(String));
        }
        for (const kind of Object.values(ResourceFileKind)) {
            for (const spec of resourceFields(kind)) {
                expect(docOf("resource", spec.key), spec.key).toEqual(expect.any(String));
            }
        }
        for (const key of PERMISSION_KEYS) {
            expect(at(schemaFor("permissions"), key).description, key).toEqual(expect.any(String));
        }
        expect(docOf("trigger", "nonsense")).toBeUndefined();
    });

    test("trigger events are unique and at least one", () => {
        const events = at(schemaFor("trigger"), "events");
        expect(events).toMatchObject({ uniqueItems: true, minItems: 1 });
        expect(holds(schemaFor("trigger"), { procedureName: "quote", events: [] })).toBe(false);
        expect(holds(schemaFor("trigger"), { procedureName: "quote", events: ["CREATED", "CREATED"] })).toBe(false);
    });

    test("a schedule needs exactly one of cron and intervalMs", () => {
        const schedule = schemaFor("schedule");
        expect(holds(schedule, { procedureName: "quote", cron: "0 3 * * *" })).toBe(true);
        expect(holds(schedule, { procedureName: "quote", intervalMs: 1000 })).toBe(true);
        expect(holds(schedule, { procedureName: "quote" })).toBe(false);
        expect(holds(schedule, { procedureName: "qu", intervalMs: 1000 })).toBe(false);
        expect(holds(schedule, { procedureName: "quote", cron: "0 3 * * *", intervalMs: 1000 })).toBe(false);
    });

    test("a middleware's match takes the four criteria and up to 16 exclude rules, none of them empty", () => {
        const middleware = (match: unknown): boolean =>
            holds(schemaFor("middleware"), { phase: "INGRESS", procedureName: "quote", match });
        expect(middleware({ pathPrefix: "/orders", exclude: [{ entrypoints: ["listOrders"] }] })).toBe(true);
        expect(middleware({ targets: [] })).toBe(false);
        expect(middleware({ exclude: [{}] })).toBe(false);
        expect(middleware({ exclude: Array.from({ length: 17 }, () => ({ methods: ["GET"] })) })).toBe(false);
        expect(middleware({ colour: "red" })).toBe(false);
    });
});

describe("the other schemas", () => {
    test("the resource schema has one branch per resource kind, each with that kind's fields", () => {
        const branches = schemaFor("resource").oneOf as JsonSchema[];
        expect(branches.map((branch) => at(branch, "kind").const)).toEqual(Object.values(ResourceFileKind));
        for (const [index, kind] of Object.values(ResourceFileKind).entries()) {
            expect(Object.keys(propertiesOf(defined(branches[index], kind)))).toEqual(
                resourceFields(kind).map((spec) => spec.key),
            );
        }
        expect(defined(branches[0], "config").required).toEqual(["kind", "value"]);
    });

    test("the permissions schema has exactly the keys the permissions document takes", () => {
        const permissions = schemaFor("permissions");
        expect(Object.keys(propertiesOf(permissions))).toEqual([...PERMISSION_KEYS]);
        expect(permissions.additionalProperties).toBe(false);
        expect(holds(permissions, { collectionPermissions: { "shop|orders": "READ" } })).toBe(true);
        expect(holds(permissions, { collectionPermissions: { "shop|": "READ" } })).toBe(false);
        expect(holds(permissions, { collectionPermissions: { shop: "READ" } })).toBe(false);
    });

    test("allSchemas names one file per guided kind, and every mirror glob points at a kind or the collection schema", () => {
        expect(allSchemas().map(([file]) => file)).toEqual(GUIDED_KINDS.map(schemaFileOf));
        expect(allSchemas().map(([, schema]) => schema)).toEqual(GUIDED_KINDS.map(schemaFor));
        for (const target of Object.values(MIRROR_SCHEMA_GLOBS)) {
            expect([...GUIDED_KINDS, COLLECTION_SCHEMA]).toContain(target);
        }
    });
});
