import { describe, expect, test } from "vitest";
import { ItemKind, type MirrorItem } from "../../src/core/layout.js";
import { importOrder, importsOf, sortForDelete, sortForWrite } from "../../src/core/push-order.js";

function names(entries: readonly { item: MirrorItem }[]): string[] {
    return entries.map(
        ({ item }) => `${item.kind}:${item.collection === undefined ? "" : `${item.collection}/`}${item.name}`,
    );
}

describe("importOrder", () => {
    test("finds the imports", () => {
        expect([
            ...importsOf(
                `import a from "procedures/lib";\nimport b from 'procedures/other';\nimport db from "db";`,
                "procedures",
            ),
        ]).toEqual(["lib", "other"]);
        expect([...importsOf('import a from "procedures/lib"; import m from "shared/money";', "shared")]).toEqual([
            "money",
        ]);
    });

    test("a shared module goes before the shared module that imports it", () => {
        const sources = new Map([
            ["app", 'import { b } from "shared/base"; import l from "procedures/zlib";'],
            ["base", ""],
            ["zlib", ""],
        ]);
        expect(importOrder(sources, "shared")).toEqual(["base", "app", "zlib"]);
    });

    test("a library goes before its importer", () => {
        expect(
            importOrder(
                new Map([
                    ["app", 'import l from "procedures/lib";'],
                    ["lib", "export default 1;"],
                ]),
                "procedures",
            ),
        ).toEqual(["lib", "app"]);
    });

    test("a chain of three", () => {
        const sources = new Map([
            ["a", 'import b from "procedures/b";'],
            ["b", 'import c from "procedures/c";'],
            ["c", ""],
        ]);
        expect(importOrder(sources, "procedures")).toEqual(["c", "b", "a"]);
    });

    test("a cycle keeps name order and imports of absent or self procedures do not block", () => {
        const cycle = new Map([
            ["x", 'import y from "procedures/y";'],
            ["y", 'import x from "procedures/x";'],
        ]);
        expect(importOrder(cycle, "procedures")).toEqual(["x", "y"]);
        expect(
            importOrder(
                new Map([["s", 'import s from "procedures/s"; import g from "procedures/gone";']]),
                "procedures",
            ),
        ).toEqual(["s"]);
    });
});

describe("sortForWrite and sortForDelete", () => {
    const orders = { procedures: ["lib", "app"], sharedModules: ["base", "addons"] };
    const entries = [
        { item: { kind: ItemKind.SHARED_MODULE, name: "addons" } },
        { item: { kind: ItemKind.SHARED_MODULE, name: "base" } },
        { item: { kind: ItemKind.DOCUMENT, name: "d1", collection: "orders" } },
        { item: { kind: ItemKind.FILE, name: "/b" } },
        { item: { kind: ItemKind.FILE, name: "/a" } },
        { item: { kind: ItemKind.STATIC_MOUNT, name: "site" } },
        { item: { kind: ItemKind.MIDDLEWARE, name: "auth" } },
        { item: { kind: ItemKind.ENTRYPOINT, name: "get" } },
        { item: { kind: ItemKind.SCHEDULE, name: "nightly" } },
        { item: { kind: ItemKind.TRIGGER, name: "t", collection: "users" } },
        { item: { kind: ItemKind.TRIGGER, name: "t", collection: "orders" } },
        { item: { kind: ItemKind.SCHEMA, name: "schema", collection: "orders" } },
        { item: { kind: ItemKind.INDEXES, name: "indexes", collection: "users" } },
        { item: { kind: ItemKind.INDEXES, name: "indexes", collection: "orders" } },
        { item: { kind: ItemKind.PROCEDURE, name: "app" } },
        { item: { kind: ItemKind.PROCEDURE, name: "lib" } },
        { item: { kind: ItemKind.RESOURCE, name: "pool" } },
        { item: { kind: ItemKind.SERVICE_SOURCE, name: "pool" } },
        { item: { kind: ItemKind.RESOURCE, name: "flags" } },
    ];

    test("shared modules and then procedures in import order first, then a service's source before its definition, then the definitions that bind them, then files and documents", () => {
        expect(names(sortForWrite(entries, orders))).toEqual([
            "sharedModule:base",
            "sharedModule:addons",
            "procedure:lib",
            "procedure:app",
            "serviceSource:pool",
            "resource:flags",
            "resource:pool",
            "schema:orders/schema",
            "indexes:orders/indexes",
            "indexes:users/indexes",
            "trigger:orders/t",
            "trigger:users/t",
            "schedule:nightly",
            "entrypoint:get",
            "middleware:auth",
            "staticMount:site",
            "file:/a",
            "file:/b",
            "document:orders/d1",
        ]);
    });

    test("deletes run in the reverse order", () => {
        expect(names(sortForDelete(entries, orders))[0]).toBe("document:orders/d1");
        expect(names(sortForDelete(entries, orders)).slice(-7)).toEqual([
            "resource:pool",
            "resource:flags",
            "serviceSource:pool",
            "procedure:app",
            "procedure:lib",
            "sharedModule:addons",
            "sharedModule:base",
        ]);
    });
});
