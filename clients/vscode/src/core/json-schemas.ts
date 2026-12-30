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
import {
    definitionFields,
    type DefinitionKind,
    type FieldSpec,
    type FieldType,
    ResourceFileKind,
    resourceFields,
} from "./codecs.js";
import { PERMISSION_KEYS } from "./permissions.js";

export type JsonSchema = Readonly<Record<string, unknown>>;

export type GuidedKind = DefinitionKind | "resource" | "indexes" | "permissions";

export const GUIDED_KINDS: readonly GuidedKind[] = [
    "entrypoint",
    "middleware",
    "staticMount",
    "schedule",
    "trigger",
    "resource",
    "indexes",
    "permissions",
];

export const COLLECTION_SCHEMA_META = "https://json-schema.org/draft/2020-12/schema";

const DRAFT = "http://json-schema.org/draft-07/schema#";
const NAME_PATTERN = "^[A-Za-z0-9_-]{1,64}$";
const ROOTED_PATH = "^/";
const COLLECTION_KEY = "^[^|]+\\|[^|]+$";
const MAX_EXCLUDE_RULES = 16;

const COMMON_DOCS: Readonly<Record<string, string>> = {
    name: "The name, the same as the file name without .json.",
    description: "Free text. A save replaces it, so leaving it out clears it.",
    enabled: "Whether it is active. Defaults to true.",
    procedureName: "The procedure it runs, by name. It must exist in the project.",
    timeoutMs: "How long one run may take, in milliseconds. Missing or 0 uses the server's default.",
};

export const FIELD_DOCS: Readonly<Record<string, string>> = {
    "entrypoint.method": "The HTTP method it answers.",
    "entrypoint.path": "The path inside the project, starting with /. {name} segments become path parameters.",
    "entrypoint.live": "Streams the procedure's answer to the browser as server-sent events, updating as data changes.",
    "middleware.phase": "INGRESS runs before the request's target, EGRESS after it.",
    "middleware.order": "An integer, 0 when missing. Within a phase, middlewares run by ascending order.",
    "middleware.match":
        "The requests it wraps, by targets, methods, pathPrefix and entrypoints. Missing or empty wraps every entrypoint.",
    "staticMount.pathPrefix": "The path prefix it serves, literal segments only. / is the project's root.",
    "staticMount.directory": "The directory of the project's file tree it serves. It does not need to exist yet.",
    "staticMount.indexFile":
        'What a request for a directory serves, relative to directory. Defaults to index.html; "" turns it off.',
    "staticMount.fallbackFile":
        "Served with 200 for any path under the prefix that names no file, as a single-page app needs.",
    "staticMount.cacheControl": "Sent as Cache-Control with every file. Defaults to no-cache.",
    "staticMount.serveHidden": "Serves names starting with a dot. Defaults to false.",
    "schedule.cron":
        "Five cron fields (minute hour day-of-month month day-of-week). Give exactly one of cron and intervalMs.",
    "schedule.intervalMs": "Fires every so many milliseconds. Give exactly one of cron and intervalMs.",
    "schedule.args": "Handed to the procedure as its args.",
    "trigger.events": "The writes that fire it: CREATED, UPDATED and DELETED.",
    "trigger.timing": "AFTER (the default) runs once the write commits; BEFORE can refuse or rewrite the document.",
    "trigger.mode": "DOCUMENT (the default) runs once per document; BATCH once per bulk save or transaction.",
    "trigger.allowCascade": "Whether writes made by the trigger fire triggers too. Defaults to false.",
    "resource.kind": "CONFIG, SECRET or SERVICE. A resource never changes kind.",
    "resource.value": "A config's value: any JSON value.",
    "resource.options": "A service's idleTimeoutMs, callTimeoutMs and maxPendingCalls, whole numbers of at least 1.",
    "match.methods": "The HTTP methods it wraps.",
    "match.pathPrefix": "The path prefix it wraps, whole segments only.",
    "match.entrypoints": "The entrypoints it wraps, by name. They do not need to exist yet.",
    "match.targets": "ENTRYPOINT, FILE (a static mount's answer) or UNROUTED (the server's 404 or 405).",
    "match.exclude": "Rules for requests to leave out. A request is left out when any rule holds for it.",
    "indexes.field": "The indexed field. A compound index joins its fields with commas.",
    "indexes.unique": "Refuses a second document with the same value.",
    "indexes.text": "A full-text index. It cannot be unique.",
    "permissions.admin": "Whether the user is an administrator.",
    "permissions.globalPermissions": "Server-wide permissions: CREATE_PROJECT and DROP_PROJECT.",
    "permissions.projectPermissions": "Data access per project: READ or READ_WRITE.",
    "permissions.collectionPermissions": "Data access per collection, keyed project|collection: READ or READ_WRITE.",
    "permissions.scriptPermissions": "Script access per project: NONE, RUN or MANAGE.",
};

export function docOf(kind: string, key: string): string | undefined {
    return FIELD_DOCS[`${kind}.${key}`] ?? COMMON_DOCS[key];
}

const TYPES: Readonly<Record<FieldType, JsonSchema>> = {
    string: { type: "string" },
    number: { type: "number" },
    boolean: { type: "boolean" },
    object: { type: "object" },
    stringArray: { type: "array", items: { type: "string" } },
    json: {},
};

function oneOfValues(values: Readonly<Record<string, string>>): JsonSchema {
    return { enum: Object.values(values) };
}

function uniqueList(items: JsonSchema): JsonSchema {
    return { type: "array", items, uniqueItems: true };
}

function documented(kind: string, key: string, schema: JsonSchema): JsonSchema {
    return { ...schema, description: docOf(kind, key) };
}

function matchRule(): Record<string, JsonSchema> {
    return {
        methods: documented("match", "methods", uniqueList(oneOfValues(EntrypointMethod))),
        pathPrefix: documented("match", "pathPrefix", { type: "string", pattern: ROOTED_PATH }),
        entrypoints: documented("match", "entrypoints", uniqueList({ type: "string", pattern: NAME_PATTERN })),
        targets: documented("match", "targets", { ...uniqueList(oneOfValues(MiddlewareTarget)), minItems: 1 }),
    };
}

function matchSchema(): JsonSchema {
    const rule: JsonSchema = { type: "object", additionalProperties: false, minProperties: 1, properties: matchRule() };
    return {
        type: "object",
        additionalProperties: false,
        properties: {
            ...matchRule(),
            exclude: documented("match", "exclude", { type: "array", maxItems: MAX_EXCLUDE_RULES, items: rule }),
        },
    };
}

const REFINEMENTS: Readonly<Record<string, () => JsonSchema>> = {
    "entrypoint.method": () => oneOfValues(EntrypointMethod),
    "entrypoint.path": () => ({ type: "string", pattern: ROOTED_PATH }),
    "middleware.phase": () => oneOfValues(MiddlewarePhase),
    "middleware.order": () => ({ type: "integer" }),
    "middleware.match": matchSchema,
    "staticMount.pathPrefix": () => ({ type: "string", pattern: ROOTED_PATH }),
    "schedule.intervalMs": () => ({ type: "number", exclusiveMinimum: 0 }),
    "trigger.events": () => ({ ...uniqueList(oneOfValues(TriggerEvent)), minItems: 1 }),
    "trigger.timing": () => oneOfValues(TriggerTiming),
    "trigger.mode": () => oneOfValues(TriggerMode),
};

const SHARED_REFINEMENTS: Readonly<Record<string, () => JsonSchema>> = {
    name: () => ({ type: "string", pattern: NAME_PATTERN }),
    procedureName: () => ({ type: "string", pattern: NAME_PATTERN }),
    timeoutMs: () => ({ type: "number", minimum: 0 }),
};

function propertyOf(kind: string, spec: FieldSpec): JsonSchema {
    const refine = REFINEMENTS[`${kind}.${spec.key}`] ?? SHARED_REFINEMENTS[spec.key];
    return documented(kind, spec.key, refine === undefined ? TYPES[spec.type] : refine());
}

function objectOf(kind: string, specs: readonly FieldSpec[], extraRequired: readonly string[] = []): JsonSchema {
    return {
        type: "object",
        additionalProperties: false,
        required: [...specs.filter((spec) => spec.required === true).map((spec) => spec.key), ...extraRequired],
        properties: Object.fromEntries(specs.map((spec) => [spec.key, propertyOf(kind, spec)])),
    };
}

function exactlyOne(first: string, second: string): JsonSchema {
    return {
        oneOf: [
            { required: [first], not: { required: [second] } },
            { required: [second], not: { required: [first] } },
        ],
    };
}

function definitionSchema(kind: DefinitionKind): JsonSchema {
    const shape = objectOf(kind, definitionFields(kind));
    return kind === "schedule" ? { ...shape, ...exactlyOne("cron", "intervalMs") } : shape;
}

function resourceSchema(): JsonSchema {
    return {
        oneOf: Object.values(ResourceFileKind).map((kind) => {
            const shape = objectOf("resource", resourceFields(kind), kind === ResourceFileKind.CONFIG ? ["value"] : []);
            const properties = shape.properties as Record<string, JsonSchema>;
            return { ...shape, properties: { ...properties, kind: { ...properties.kind, const: kind } } };
        }),
    };
}

function indexesSchema(): JsonSchema {
    const field = documented("indexes", "field", { type: "string", minLength: 1 });
    const spelledOut: JsonSchema = {
        type: "object",
        additionalProperties: false,
        required: ["field"],
        properties: {
            field,
            unique: documented("indexes", "unique", { type: "boolean" }),
            text: documented("indexes", "text", { type: "boolean" }),
        },
        not: { required: ["unique", "text"], properties: { unique: { const: true }, text: { const: true } } },
    };
    return { type: "array", items: { anyOf: [{ type: "string", minLength: 1 }, spelledOut] } };
}

function grants(values: Readonly<Record<string, string>>): JsonSchema {
    return { type: "object", additionalProperties: oneOfValues(values) };
}

const PERMISSION_PROPERTIES: Readonly<Record<(typeof PERMISSION_KEYS)[number], () => JsonSchema>> = {
    admin: () => ({ type: "boolean" }),
    globalPermissions: () => uniqueList(oneOfValues(GlobalPermission)),
    projectPermissions: () => grants(DataPermission),
    collectionPermissions: () => ({ ...grants(DataPermission), propertyNames: { pattern: COLLECTION_KEY } }),
    scriptPermissions: () => grants(ScriptPermission),
};

function permissionsSchema(): JsonSchema {
    return {
        type: "object",
        additionalProperties: false,
        properties: Object.fromEntries(
            PERMISSION_KEYS.map((key) => [key, documented("permissions", key, PERMISSION_PROPERTIES[key]())]),
        ),
    };
}

const BUILDERS: Readonly<Record<GuidedKind, () => JsonSchema>> = {
    entrypoint: () => definitionSchema("entrypoint"),
    middleware: () => definitionSchema("middleware"),
    staticMount: () => definitionSchema("staticMount"),
    schedule: () => definitionSchema("schedule"),
    trigger: () => definitionSchema("trigger"),
    resource: resourceSchema,
    indexes: indexesSchema,
    permissions: permissionsSchema,
};

export function schemaFor(kind: GuidedKind): JsonSchema {
    return { $schema: DRAFT, title: `MPP ${kind}`, ...BUILDERS[kind]() };
}

export function schemaFileOf(kind: GuidedKind): string {
    return `${kind}.schema.json`;
}

export function allSchemas(): [string, JsonSchema][] {
    return GUIDED_KINDS.map((kind) => [schemaFileOf(kind), schemaFor(kind)]);
}

export const COLLECTION_SCHEMA = "collectionSchema";

export type SchemaTarget = GuidedKind | typeof COLLECTION_SCHEMA;

export const MIRROR_SCHEMA_GLOBS: Readonly<Record<string, SchemaTarget>> = {
    "entrypoints/*.json": "entrypoint",
    "middlewares/*.json": "middleware",
    "mounts/*.json": "staticMount",
    "schedules/*.json": "schedule",
    "resources/*.json": "resource",
    "collections/*/triggers/*.json": "trigger",
    "collections/*/indexes.json": "indexes",
    "collections/*/schema.json": COLLECTION_SCHEMA,
};

export const REMOTE_SCHEMA_PREFIX = "mpp-remote:/*/*/";

export const PERMISSIONS_SCHEMA_GLOB = "mpp-user:/*/*.json";
