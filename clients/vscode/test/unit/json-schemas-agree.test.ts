import { describe, expect, test } from "vitest";
import { decodeDefinition, decodeIndexes, decodeResource } from "../../src/core/codecs.js";
import { type GuidedKind, schemaFor } from "../../src/core/json-schemas.js";
import { ItemKind } from "../../src/core/layout.js";
import { permissionsOf } from "../../src/core/permissions.js";
import { holds } from "./support/schema-check.js";

interface Fixture {
    readonly kind: GuidedKind;
    readonly label: string;
    readonly value: unknown;
}

const NAME = "sample";

function decodes(kind: GuidedKind, value: unknown): boolean {
    const text = JSON.stringify(value);
    try {
        if (kind === "permissions") {
            permissionsOf(text);
        } else if (kind === "indexes") {
            decodeIndexes({ kind: ItemKind.INDEXES, name: "indexes", collection: "orders" }, text);
        } else if (kind === "resource") {
            decodeResource({ kind: ItemKind.RESOURCE, name: NAME }, text);
        } else {
            decodeDefinition(kind, { kind, name: NAME, collection: "orders" }, text);
        }
        return true;
    } catch {
        return false;
    }
}

const VALID: readonly Fixture[] = [
    {
        kind: "entrypoint",
        label: "an entrypoint",
        value: {
            name: NAME,
            method: "GET",
            path: "/orders/{id}",
            procedureName: "quote",
            timeoutMs: 5000,
            live: false,
        },
    },
    {
        kind: "middleware",
        label: "a middleware",
        value: {
            phase: "INGRESS",
            order: 10,
            match: { pathPrefix: "/orders", targets: ["ENTRYPOINT"] },
            procedureName: "quote",
        },
    },
    {
        kind: "staticMount",
        label: "a static mount",
        value: { pathPrefix: "/", directory: "/public", indexFile: "", serveHidden: false },
    },
    { kind: "schedule", label: "a schedule", value: { procedureName: "quote", cron: "0 3 * * *", args: { days: 1 } } },
    {
        kind: "trigger",
        label: "a trigger",
        value: {
            procedureName: "quote",
            events: ["CREATED", "DELETED"],
            timing: "BEFORE",
            mode: "DOCUMENT",
            allowCascade: true,
        },
    },
    { kind: "resource", label: "a config", value: { kind: "CONFIG", value: { beta: true }, description: "flags" } },
    { kind: "resource", label: "a config holding null", value: { kind: "CONFIG", value: null } },
    { kind: "resource", label: "a secret", value: { kind: "SECRET", enabled: true } },
    { kind: "resource", label: "a service", value: { kind: "SERVICE", options: { idleTimeoutMs: 1000 } } },
    {
        kind: "indexes",
        label: "indexes",
        value: ["email", { field: "sku", unique: true }, { field: "body", text: true }],
    },
    { kind: "indexes", label: "indexes with a false flag", value: [{ field: "sku", unique: false, text: true }] },
    {
        kind: "permissions",
        label: "permissions",
        value: {
            admin: false,
            globalPermissions: ["CREATE_PROJECT"],
            projectPermissions: { shop: "READ" },
            collectionPermissions: { "shop|orders": "READ_WRITE" },
            scriptPermissions: { shop: "RUN" },
        },
    },
    { kind: "permissions", label: "empty permissions", value: {} },
];

const INVALID: readonly Fixture[] = [
    {
        kind: "entrypoint",
        label: "an entrypoint with an unknown field",
        value: { method: "GET", path: "/a", procedureName: "quote", verb: "GET" },
    },
    { kind: "entrypoint", label: "an entrypoint missing its path", value: { method: "GET", procedureName: "quote" } },
    {
        kind: "entrypoint",
        label: "an entrypoint whose live is a string",
        value: { method: "GET", path: "/a", procedureName: "quote", live: "yes" },
    },
    { kind: "middleware", label: "a middleware missing its phase", value: { procedureName: "quote" } },
    {
        kind: "middleware",
        label: "a middleware whose match is a list",
        value: { phase: "INGRESS", procedureName: "quote", match: [] },
    },
    { kind: "staticMount", label: "a static mount missing its directory", value: { pathPrefix: "/" } },
    { kind: "schedule", label: "a schedule missing its procedure", value: { cron: "0 3 * * *" } },
    {
        kind: "schedule",
        label: "a schedule whose args is a number",
        value: { procedureName: "quote", intervalMs: 5, args: 3 },
    },
    { kind: "trigger", label: "a trigger missing its events", value: { procedureName: "quote" } },
    {
        kind: "trigger",
        label: "a trigger whose events is a string",
        value: { procedureName: "quote", events: "CREATED" },
    },
    {
        kind: "trigger",
        label: "a trigger with an unknown field",
        value: { procedureName: "quote", events: ["CREATED"], when: "now" },
    },
    { kind: "resource", label: "a resource of an unknown kind", value: { kind: "cache" } },
    { kind: "resource", label: "a config without a value", value: { kind: "CONFIG" } },
    { kind: "resource", label: "a secret holding a value", value: { kind: "SECRET", value: "sk_live" } },
    { kind: "resource", label: "a service with a value", value: { kind: "SERVICE", value: 1 } },
    { kind: "indexes", label: "indexes that are an object", value: { field: "a" } },
    { kind: "indexes", label: "a unique text index", value: [{ field: "body", unique: true, text: true }] },
    { kind: "indexes", label: "an index with an unknown field", value: [{ field: "a", sparse: true }] },
    { kind: "indexes", label: "an index with an empty name", value: [""] },
    { kind: "permissions", label: "an unknown permission key", value: { owner: true } },
    { kind: "permissions", label: "an unknown global permission", value: { globalPermissions: ["FLY"] } },
    { kind: "permissions", label: "an unknown grant level", value: { projectPermissions: { shop: "ALL" } } },
    {
        kind: "permissions",
        label: "a collection key without its project",
        value: { collectionPermissions: { orders: "READ" } },
    },
    { kind: "permissions", label: "a non-boolean admin", value: { admin: "yes" } },
];

describe("the schemas agree with what a push accepts", () => {
    test.each(VALID)("$label passes the schema and the decoder", ({ kind, value }) => {
        expect(decodes(kind, value)).toBe(true);
        expect(holds(schemaFor(kind), value)).toBe(true);
    });

    test.each(INVALID)("$label fails the schema and the decoder", ({ kind, value }) => {
        expect(decodes(kind, value)).toBe(false);
        expect(holds(schemaFor(kind), value)).toBe(false);
    });
});
