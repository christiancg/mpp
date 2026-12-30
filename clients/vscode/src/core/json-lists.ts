import {
    DataPermission,
    EntrypointMethod,
    GlobalPermission,
    MiddlewareTarget,
    ScriptPermission,
    TriggerEvent,
} from "mpp-client";
import { type Edit, findNodeAtLocation, modify, type Node, parseTree, type ParseError } from "jsonc-parser";
import type { GuidedKind } from "./json-schemas.js";

export type TextEdit = Edit;

export type ListKeys = "project" | "projectCollection";

export interface ListField {
    readonly id: string;
    readonly kind: GuidedKind;
    readonly path: readonly string[];
    readonly shape: "array" | "map";
    readonly label: string;
    readonly values: readonly string[];
    readonly keys?: ListKeys;
}

export interface ListEntry {
    readonly value: string;
    readonly offset: number;
    readonly index: number;
}

export interface ListLocation {
    readonly field: ListField;
    readonly keyOffset: number;
    readonly size: number;
    readonly entries: readonly ListEntry[];
}

export interface Grant {
    readonly key: string;
    readonly level: string;
}

const DATA_LEVELS = Object.values(DataPermission);

export const LIST_FIELDS: readonly ListField[] = [
    {
        id: "permissions.globalPermissions",
        kind: "permissions",
        path: ["globalPermissions"],
        shape: "array",
        label: "global permission",
        values: Object.values(GlobalPermission),
    },
    {
        id: "permissions.projectPermissions",
        kind: "permissions",
        path: ["projectPermissions"],
        shape: "map",
        label: "project grant",
        values: DATA_LEVELS,
        keys: "project",
    },
    {
        id: "permissions.collectionPermissions",
        kind: "permissions",
        path: ["collectionPermissions"],
        shape: "map",
        label: "collection grant",
        values: DATA_LEVELS,
        keys: "projectCollection",
    },
    {
        id: "permissions.scriptPermissions",
        kind: "permissions",
        path: ["scriptPermissions"],
        shape: "map",
        label: "script grant",
        values: Object.values(ScriptPermission),
        keys: "project",
    },
    {
        id: "trigger.events",
        kind: "trigger",
        path: ["events"],
        shape: "array",
        label: "event",
        values: Object.values(TriggerEvent),
    },
    {
        id: "middleware.methods",
        kind: "middleware",
        path: ["match", "methods"],
        shape: "array",
        label: "method",
        values: Object.values(EntrypointMethod),
    },
    {
        id: "middleware.targets",
        kind: "middleware",
        path: ["match", "targets"],
        shape: "array",
        label: "target",
        values: Object.values(MiddlewareTarget),
    },
];

const FORMATTING = { formattingOptions: { insertSpaces: true, tabSize: 4, eol: "\n" } };
const STRICT_JSON = { disallowComments: true, allowTrailingComma: false };

export function listField(id: string): ListField | undefined {
    return LIST_FIELDS.find((field) => field.id === id);
}

interface ParsedNode extends Node {
    readonly parent: ParsedNode;
    readonly children: ParsedNode[];
}

function arrayEntries(node: ParsedNode): ListEntry[] {
    return node.children.flatMap((child, index) =>
        child.type === "string" ? [{ value: child.value as string, offset: child.offset, index }] : [],
    );
}

function mapEntries(node: ParsedNode): ListEntry[] {
    return node.children.map((property, index) => {
        const [key] = property.children as [ParsedNode];
        return { value: key.value as string, offset: property.offset, index };
    });
}

function locate(root: Node, field: ListField): ListLocation | undefined {
    const node = findNodeAtLocation(root, [...field.path]) as ParsedNode | undefined;
    const shape = field.shape === "array" ? "array" : "object";
    if (node?.type !== shape) {
        return undefined;
    }
    const entries = field.shape === "array" ? arrayEntries(node) : mapEntries(node);
    return { field, keyOffset: node.parent.offset, size: node.children.length, entries };
}

export function listsIn(kind: GuidedKind, text: string): ListLocation[] {
    const errors: ParseError[] = [];
    const root = parseTree(text, errors, STRICT_JSON);
    if (root?.type !== "object" || errors.length > 0) {
        return [];
    }
    return LIST_FIELDS.filter((field) => field.kind === kind).flatMap((field) => locate(root, field) ?? []);
}

export function missingValues(location: ListLocation): string[] {
    const present = new Set(location.entries.map((entry) => entry.value));
    return location.field.values.filter((value) => !present.has(value));
}

export function addEdit(text: string, location: ListLocation, entry: string | Grant): TextEdit[] {
    const { path } = location.field;
    if (typeof entry === "string") {
        return modify(text, [...path, location.size], entry, { ...FORMATTING, isArrayInsertion: true });
    }
    return modify(text, [...path, entry.key], entry.level, FORMATTING);
}

export function removeEdit(text: string, location: ListLocation, value: string): TextEdit[] {
    const entry = location.entries.find((candidate) => candidate.value === value);
    if (entry === undefined) {
        return [];
    }
    const step = location.field.shape === "array" ? entry.index : entry.value;
    return modify(text, [...location.field.path, step], undefined, FORMATTING);
}
