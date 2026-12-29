import { MappingError, type Document, type Value } from "mpp-client";
import { formatCustom, isCustomValue, looksCustom, parseCustom } from "mpp-client/internal/custom-values.js";
import { ItemKind, pathOf, type MirrorItem } from "./layout.js";

export class CodecError extends Error {
    readonly path: string;
    readonly problem: string;

    constructor(path: string, problem: string) {
        super(`${path}: ${problem}`);
        this.name = "CodecError";
        this.path = path;
        this.problem = problem;
    }
}

export type FieldType = "string" | "number" | "boolean" | "object" | "stringArray" | "json";

export interface FieldSpec {
    readonly key: string;
    readonly type: FieldType;
    readonly required?: boolean;
}

export type DefinitionKind = "entrypoint" | "middleware" | "mount" | "schedule" | "trigger";

const NAME_FIELD: FieldSpec = { key: "name", type: "string" };
const DESCRIPTION: FieldSpec = { key: "description", type: "string" };
const ENABLED: FieldSpec = { key: "enabled", type: "boolean" };
const PROCEDURE_NAME: FieldSpec = { key: "procedureName", type: "string", required: true };
const TIMEOUT: FieldSpec = { key: "timeoutMs", type: "number" };

const SPECS: Readonly<Record<DefinitionKind, readonly FieldSpec[]>> = {
    entrypoint: [
        NAME_FIELD,
        { key: "method", type: "string", required: true },
        { key: "path", type: "string", required: true },
        PROCEDURE_NAME,
        TIMEOUT,
        DESCRIPTION,
        ENABLED,
        { key: "live", type: "boolean" },
    ],
    middleware: [
        NAME_FIELD,
        { key: "phase", type: "string", required: true },
        { key: "order", type: "number" },
        { key: "match", type: "object" },
        PROCEDURE_NAME,
        TIMEOUT,
        DESCRIPTION,
        ENABLED,
    ],
    mount: [
        NAME_FIELD,
        { key: "pathPrefix", type: "string", required: true },
        { key: "directory", type: "string", required: true },
        { key: "indexFile", type: "string" },
        { key: "fallbackFile", type: "string" },
        { key: "cacheControl", type: "string" },
        { key: "serveHidden", type: "boolean" },
        DESCRIPTION,
        ENABLED,
    ],
    schedule: [
        NAME_FIELD,
        PROCEDURE_NAME,
        { key: "cron", type: "string" },
        { key: "intervalMs", type: "number" },
        { key: "args", type: "object" },
        TIMEOUT,
        DESCRIPTION,
        ENABLED,
    ],
    trigger: [
        NAME_FIELD,
        PROCEDURE_NAME,
        { key: "events", type: "stringArray", required: true },
        { key: "timing", type: "string" },
        { key: "mode", type: "string" },
        { key: "allowCascade", type: "boolean" },
        TIMEOUT,
        ENABLED,
    ],
};

export function definitionFields(kind: DefinitionKind): readonly FieldSpec[] {
    return SPECS[kind];
}

export const ResourceFileKind = { CONFIG: "config", SECRET: "secret", SERVICE: "service" } as const;
export type ResourceFileKind = (typeof ResourceFileKind)[keyof typeof ResourceFileKind];

export const SECRET_VALUE_REFUSAL =
    "a secret's value never goes in the mirror: set it with MPP: Set Secret Value... in the MPP view";

const KIND: FieldSpec = { key: "kind", type: "string", required: true };
const VALUE_KEY = "value";

const RESOURCE_SPECS: Readonly<Record<ResourceFileKind, readonly FieldSpec[]>> = {
    config: [NAME_FIELD, KIND, DESCRIPTION, ENABLED, { key: VALUE_KEY, type: "json" }],
    secret: [NAME_FIELD, KIND, DESCRIPTION, ENABLED],
    service: [NAME_FIELD, KIND, DESCRIPTION, ENABLED, { key: "options", type: "object" }],
};

export function resourceFields(kind: ResourceFileKind): readonly FieldSpec[] {
    return RESOURCE_SPECS[kind];
}

const encoder = new TextEncoder();
const decoder = new TextDecoder("utf-8", { fatal: true });

export function bytesOf(text: string): Uint8Array {
    return encoder.encode(text);
}

export function textOf(path: string, bytes: Uint8Array): string {
    try {
        return decoder.decode(bytes);
    } catch {
        throw new CodecError(path, "is not valid UTF-8");
    }
}

export function isDefinitionKind(kind: ItemKind): kind is DefinitionKind {
    return kind in SPECS;
}

export function toPlain(value: unknown): unknown {
    if (isCustomValue(value)) {
        return formatCustom(value);
    }
    if (Array.isArray(value)) {
        return value.map(toPlain);
    }
    if (typeof value === "object" && value !== null) {
        return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, toPlain(item)]));
    }
    return value;
}

export function fromPlain(value: unknown): Value {
    if (typeof value === "string" && looksCustom(value)) {
        return parseCustom(value);
    }
    if (Array.isArray(value)) {
        return value.map(fromPlain);
    }
    if (typeof value === "object" && value !== null) {
        return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, fromPlain(item)]));
    }
    return value as Value;
}

function fromFile(path: string, value: unknown): Value {
    try {
        return fromPlain(value);
    } catch (failure) {
        if (failure instanceof MappingError && failure.cause instanceof Error) {
            throw new CodecError(path, `holds an invalid value (${failure.cause.message})`);
        }
        throw failure;
    }
}

export function prettyJson(value: unknown): string {
    return `${JSON.stringify(toPlain(value), undefined, 4)}\n`;
}

function parseJson(path: string, text: string): unknown {
    try {
        return JSON.parse(text);
    } catch (failure) {
        throw new CodecError(path, `is not valid JSON (${(failure as Error).message})`);
    }
}

function parseObject(path: string, text: string): Record<string, unknown> {
    const parsed = parseJson(path, text);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
        throw new CodecError(path, "must hold a JSON object");
    }
    return parsed as Record<string, unknown>;
}

const TYPE_CHECKS: Record<FieldType, (value: unknown) => boolean> = {
    string: (value) => typeof value === "string",
    number: (value) => typeof value === "number",
    boolean: (value) => typeof value === "boolean",
    object: (value) => typeof value === "object" && value !== null && !Array.isArray(value),
    stringArray: (value) => Array.isArray(value) && value.every((item) => typeof item === "string"),
    json: () => true,
};

const TYPE_NAMES: Record<FieldType, string> = {
    string: "a string",
    number: "a number",
    boolean: "a boolean",
    object: "an object",
    stringArray: "an array of strings",
    json: "any JSON value",
};

function hasType(value: unknown, type: FieldType): boolean {
    return TYPE_CHECKS[type](value);
}

function adoptName(path: string, fields: Record<string, unknown>, key: string, expected: string): void {
    const named = fields[key];
    if (named === undefined) {
        fields[key] = expected;
    } else if (named !== expected) {
        throw new CodecError(path, `"${key}" is ${JSON.stringify(named)} but the file name says "${expected}"`);
    }
}

export function encodeDefinition(kind: DefinitionKind, raw: Document): string {
    const picked: Record<string, unknown> = {};
    for (const { key } of SPECS[kind]) {
        const value = raw[key];
        if (value !== undefined && value !== null) {
            picked[key] = value;
        }
    }
    return prettyJson(picked);
}

function decodeFields(
    path: string,
    item: MirrorItem,
    fields: Record<string, unknown>,
    specs: readonly FieldSpec[],
): Record<string, unknown> {
    const unknown = Object.keys(fields).filter((key) => !specs.some((spec) => spec.key === key));
    if (unknown.length > 0) {
        throw new CodecError(path, `unknown field(s) ${unknown.map((key) => `"${key}"`).join(", ")}`);
    }
    adoptName(path, fields, "name", item.name);
    const decoded: Record<string, unknown> = {};
    for (const { key, type, required } of specs) {
        const value = fields[key];
        if (value === undefined || value === null) {
            if (required === true) {
                throw new CodecError(path, `"${key}" is required`);
            }
        } else if (!hasType(value, type)) {
            throw new CodecError(path, `"${key}" must be ${TYPE_NAMES[type]}`);
        } else {
            decoded[key] = value;
        }
    }
    return fromFile(path, decoded) as Record<string, unknown>;
}

export function decodeDefinition(kind: DefinitionKind, item: MirrorItem, text: string): Record<string, unknown> {
    const path = pathOf(item);
    return decodeFields(path, item, parseObject(path, text), SPECS[kind]);
}

function isResourceFileKind(kind: unknown): kind is ResourceFileKind {
    return typeof kind === "string" && kind in RESOURCE_SPECS;
}

function isNonEmptyObject(value: unknown): value is Record<string, unknown> {
    return hasType(value, "object") && Object.keys(value as object).length > 0;
}

export function encodeResource(raw: Document): string {
    const picked: Record<string, unknown> = { name: raw.name, kind: raw.kind };
    if (typeof raw.description === "string") {
        picked.description = raw.description;
    }
    if (typeof raw.enabled === "boolean") {
        picked.enabled = raw.enabled;
    }
    if (raw.kind === ResourceFileKind.CONFIG) {
        picked.value = raw.value ?? null;
    }
    const options = raw.options;
    if (raw.kind === ResourceFileKind.SERVICE && isNonEmptyObject(options)) {
        picked.options = options;
    }
    return prettyJson(picked);
}

export function decodeResource(item: MirrorItem, text: string): Record<string, unknown> & { kind: ResourceFileKind } {
    const path = pathOf(item);
    const fields = parseObject(path, text);
    const kind = fields.kind;
    if (!isResourceFileKind(kind)) {
        throw new CodecError(path, `"kind" must be one of ${Object.keys(RESOURCE_SPECS).join(", ")}`);
    }
    if (kind === ResourceFileKind.SECRET && Object.hasOwn(fields, VALUE_KEY)) {
        throw new CodecError(path, SECRET_VALUE_REFUSAL);
    }
    if (kind === ResourceFileKind.CONFIG && !Object.hasOwn(fields, VALUE_KEY)) {
        throw new CodecError(path, `"${VALUE_KEY}" is required`);
    }
    const decoded = decodeFields(path, item, fields, RESOURCE_SPECS[kind]);
    if (kind === ResourceFileKind.CONFIG && fields.value === null) {
        decoded.value = null;
    }
    return { ...decoded, kind };
}

export function encodeDocument(document: Document): string {
    return prettyJson(document);
}

export function decodeDocument(item: MirrorItem, text: string): Document {
    const path = pathOf(item);
    const fields = parseObject(path, text);
    adoptName(path, fields, "_id", item.name);
    return fromFile(path, fields) as Document;
}

export function decodeSchema(item: MirrorItem, text: string): Document {
    const path = pathOf(item);
    return fromFile(path, parseObject(path, text)) as Document;
}

const NOT_INDEXES = 'must be a JSON array of field names or {"fieldName", "unique"} or {"fieldName", "text"} objects';

const TEXT_NOT_UNIQUE = "a text index cannot be unique";

export interface IndexSpec {
    readonly fieldName: string;
    readonly unique: boolean;
    readonly text: boolean;
}

function keyOf(index: IndexSpec): string {
    return `${index.fieldName}\u0000${index.text ? "text" : ""}`;
}

export function sortedIndexes(indexes: readonly IndexSpec[]): IndexSpec[] {
    const byKey = new Map<string, IndexSpec>();
    for (const index of indexes) {
        const key = keyOf(index);
        byKey.set(key, { ...index, unique: index.unique || byKey.get(key)?.unique === true });
    }
    return [...byKey.keys()].sort().flatMap((key) => byKey.get(key) ?? []);
}

function spellingOf(index: IndexSpec): string | Record<string, unknown> {
    if (index.text) {
        return { fieldName: index.fieldName, text: true };
    }
    return index.unique ? { fieldName: index.fieldName, unique: true } : index.fieldName;
}

export function encodeIndexes(indexes: readonly IndexSpec[]): string {
    return prettyJson(sortedIndexes(indexes).map(spellingOf));
}

function indexIn(path: string, element: unknown): IndexSpec {
    const spelled: unknown = typeof element === "string" ? { fieldName: element } : element;
    if (typeof spelled === "object" && spelled !== null && !Array.isArray(spelled)) {
        const { fieldName, unique = false, text = false, ...unknown } = spelled as Record<string, unknown>;
        if (
            typeof fieldName === "string" &&
            fieldName.trim() !== "" &&
            typeof unique === "boolean" &&
            typeof text === "boolean" &&
            Object.keys(unknown).length === 0
        ) {
            if (unique && text) {
                throw new CodecError(path, TEXT_NOT_UNIQUE);
            }
            return { fieldName, unique, text };
        }
    }
    throw new CodecError(path, NOT_INDEXES);
}

export function decodeIndexes(item: MirrorItem, text: string): IndexSpec[] {
    const path = pathOf(item);
    const parsed = parseJson(path, text);
    if (!Array.isArray(parsed)) {
        throw new CodecError(path, NOT_INDEXES);
    }
    return sortedIndexes(parsed.map((element) => indexIn(path, element)));
}
