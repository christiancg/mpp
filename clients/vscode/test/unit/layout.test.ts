import { describe, expect, test } from "vitest";
import {
    ItemKind,
    itemOf,
    MIRRORED_FOLDERS,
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
    [{ kind: ItemKind.MOUNT, name: "site" }, "mounts/site.json"],
    [{ kind: ItemKind.SCHEDULE, name: "nightly" }, "schedules/nightly.json"],
    [{ kind: ItemKind.TRIGGER, name: "audit", collection: "orders" }, "collections/orders/triggers/audit.json"],
    [{ kind: ItemKind.SCHEMA, name: "schema", collection: "orders" }, "collections/orders/schema.json"],
    [{ kind: ItemKind.FILE, name: "/public/index.html" }, "files/public/index.html"],
    [{ kind: ItemKind.DOCUMENT, name: "o-1", collection: "orders" }, "data/orders/o-1.json"],
];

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
        "collections/orders/other.json",
        "collections/orders/triggers/a/b.json",
        "collections/orders/schema.json/extra",
        "collections/bad name/schema.json",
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

    test("shared modules are a mirrored folder", () => {
        expect(MIRRORED_FOLDERS).toContain("shared");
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
