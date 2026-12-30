import { describe, expect, test } from "vitest";
import {
    companionOf,
    IDENTIFIER_RULE,
    identifierProblem,
    ItemKind,
    itemOf,
    kindLabel,
    MIRRORED_FOLDERS,
    NAME_RULE,
    nameProblem,
    normalizePath,
    pathOf,
    remoteFilePath,
    type MirrorItem,
} from "../../src/core/layout.js";

const ITEMS: readonly [MirrorItem, string][] = [
    [{ kind: ItemKind.PROCEDURE, name: "getOrder" }, "procedures/getOrder.js"],
    [{ kind: ItemKind.SHARED_MODULE, name: "pg-driver" }, "shared/pg-driver.js"],
    [{ kind: ItemKind.ENTRYPOINT, name: "get-order" }, "entrypoints/get-order.json"],
    [{ kind: ItemKind.MIDDLEWARE, name: "auth" }, "middlewares/auth.json"],
    [{ kind: ItemKind.STATIC_MOUNT, name: "site" }, "mounts/site.json"],
    [{ kind: ItemKind.SCHEDULE, name: "nightly" }, "schedules/nightly.json"],
    [{ kind: ItemKind.RESOURCE, name: "pgPool" }, "resources/pgPool.json"],
    [{ kind: ItemKind.SERVICE_SOURCE, name: "pgPool" }, "resources/pgPool.js"],
    [{ kind: ItemKind.TRIGGER, name: "audit", collection: "orders" }, "collections/orders/triggers/audit.json"],
    [{ kind: ItemKind.SCHEMA, name: "schema", collection: "orders" }, "collections/orders/schema.json"],
    [{ kind: ItemKind.INDEXES, name: "indexes", collection: "orders" }, "collections/orders/indexes.json"],
    [{ kind: ItemKind.FILE, name: "/public/index.html" }, "files/public/index.html"],
    [{ kind: ItemKind.DOCUMENT, name: "o-1", collection: "orders" }, "data/orders/o-1.json"],
];

describe("the name rules", () => {
    test.each([
        ["abc", undefined, undefined],
        ["stripe-key_2", undefined, undefined],
        ["a".repeat(64), undefined, undefined],
        ["ab", NAME_RULE, undefined],
        ["", NAME_RULE, IDENTIFIER_RULE],
        ["a".repeat(65), NAME_RULE, IDENTIFIER_RULE],
        ["bad name", NAME_RULE, IDENTIFIER_RULE],
    ])("%j as a name and as an _id", (text, asName, asId) => {
        expect(nameProblem(text)).toBe(asName);
        expect(identifierProblem(text)).toBe(asId);
    });
});

describe("layout", () => {
    test.each(ITEMS)("%o round-trips through %s", (item, path) => {
        expect(pathOf(item)).toBe(path);
        expect(itemOf(path)).toEqual(item);
    });

    test.each([
        ".mpp/state.json",
        "procedures/x.js.swp",
        "procedures/a/b.js",
        "procedures/bad name.js",
        "procedures/.js",
        "entrypoints/x.js",
        "shared/bad name.js",
        "shared/a/b.js",
        "shared/lib.json",
        "shared/.js",
        "resources/pgPool.mjs",
        "resources/pg/pool.js",
        "resources/bad.name.json",
        "resources/.json",
        "collections/orders/other.json",
        "collections/orders/triggers/a/b.json",
        "collections/orders/schema.json/extra",
        "collections/bad name/schema.json",
        "collections/orders/indexes.js",
        "collections/orders/indexes.json/extra",
        "collections/bad name/indexes.json",
        "collections",
        "data/orders",
        "data/orders/a.txt",
        "data/orders/a/b.json",
        "files",
        "files/",
        "files/a//b",
        "files/../escape",
        "files/a:b",
        "files/café",
        "unknown/x.json",
        "",
    ])("%s is not a mirrored item", (path) => {
        expect(itemOf(path)).toBeUndefined();
    });

    test.each([
        [ItemKind.PROCEDURE, "procedure"],
        [ItemKind.STATIC_MOUNT, "static mount"],
        [ItemKind.SHARED_MODULE, "shared module"],
        [ItemKind.SERVICE_SOURCE, "service source"],
    ])("%s is shown as %s", (kind, label) => {
        expect(kindLabel(kind)).toBe(label);
    });

    test("shared modules are a mirrored folder", () => {
        expect(MIRRORED_FOLDERS).toContain("shared");
    });

    test("resources are one mirrored folder holding both files of a resource", () => {
        expect(MIRRORED_FOLDERS.filter((folder) => folder === "resources")).toEqual(["resources"]);
    });

    test("a resource's definition and a service's source are each other's companion", () => {
        expect(companionOf({ kind: ItemKind.RESOURCE, name: "pg" })).toEqual({
            kind: ItemKind.SERVICE_SOURCE,
            name: "pg",
        });
        expect(companionOf({ kind: ItemKind.SERVICE_SOURCE, name: "pg" })).toEqual({
            kind: ItemKind.RESOURCE,
            name: "pg",
        });
        expect(companionOf({ kind: ItemKind.PROCEDURE, name: "pg" })).toBeUndefined();
    });

    test("Windows separators are normalised", () => {
        expect(normalizePath("procedures\\getOrder.js")).toBe("procedures/getOrder.js");
        expect(itemOf("files\\public\\app.css")).toEqual({ kind: ItemKind.FILE, name: "/public/app.css" });
    });

    test("a mirrored file path maps to the project's file path", () => {
        expect(remoteFilePath("files/public/index.html")).toBe("/public/index.html");
    });

    test("hidden files are mirrored like any other file", () => {
        expect(itemOf("files/.well-known/security.txt")).toEqual({
            kind: ItemKind.FILE,
            name: "/.well-known/security.txt",
        });
    });
});
