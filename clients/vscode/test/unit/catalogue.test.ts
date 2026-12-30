import { ConflictError, ForbiddenError, MppError, NotFoundError } from "mpp-client";
import { beforeEach, describe, expect, test } from "vitest";
import { ClientGateway, UPLOAD_THRESHOLD_BYTES } from "../../src/core/catalogue.js";
import { bytesOf, CodecError } from "../../src/core/codecs.js";
import { contentVersion, RemoteChangedError } from "../../src/core/gateway.js";
import { ItemKind } from "../../src/core/layout.js";
import { FakeProject } from "./support/fake-project.js";

let remote: FakeProject;
let gateway: ClientGateway;

function text(content: Uint8Array | undefined): string {
    return new TextDecoder().decode(content);
}

beforeEach(() => {
    remote = new FakeProject();
    gateway = new ClientGateway(remote.asProject(), remote.asSharedModules());
    remote.procedures$.put("getOrder", { source: "return 1;", description: "orders", enabled: false }, 4);
    remote.entrypoints$.put(
        "getOrder",
        { method: "GET", path: "/orders/{id}", procedureName: "getOrder", url: "/shop/orders/{id}" },
        2,
    );
    remote.middlewares$.put("auth", { phase: "INGRESS", procedureName: "getOrder" });
    remote.staticMounts$.put("site", { pathPrefix: "/", directory: "/public" });
    remote.schedules$.put("nightly", { procedureName: "getOrder", intervalMs: 1000 });
    remote.triggers$.put("audit", { procedureName: "getOrder", events: ["CREATED"], collection: "orders" });
    remote.collections.add("orders").add("script_runs").add("plain");
    remote.schemas.set("orders", { type: "object" });
    remote.indexes.set("orders", ["status"]);
    remote.documents.set("orders", new Map([["o1", { _id: "o1", total: 3 }]]));
    remote.putFile("/public/index.html", "<h1>hi</h1>");
});

describe("listing", () => {
    test("lists every kind with its version and canonical content", async () => {
        const listing = await gateway.listing([{ kind: ItemKind.DOCUMENT, name: "o1", collection: "orders" }]);
        expect([...listing.entries.keys()].sort()).toEqual([
            "collections/orders/indexes.json",
            "collections/orders/schema.json",
            "collections/orders/triggers/audit.json",
            "data/orders/o1.json",
            "entrypoints/getOrder.json",
            "files/public/index.html",
            "middlewares/auth.json",
            "mounts/site.json",
            "procedures/getOrder.js",
            "schedules/nightly.json",
        ]);
        expect(listing.forbidden.size).toBe(0);
        expect(text(listing.entries.get("procedures/getOrder.js")?.content)).toBe("return 1;");
        expect(listing.entries.get("procedures/getOrder.js")?.version).toBe(4);
        expect(text(listing.entries.get("entrypoints/getOrder.json")?.content)).not.toContain("url");
        expect(listing.entries.get("files/public/index.html")).toEqual({ version: "101" });
        const schema = listing.entries.get("collections/orders/schema.json");
        expect(schema?.version).toBe(contentVersion(schema?.content ?? new Uint8Array()));
        expect(remote.calls).toContain("LIST_PROCEDURES true");
    });

    test("a schedule is pulled with its args, so a push of it keeps them", async () => {
        remote.schedules$.put("weekly", {
            procedureName: "getOrder",
            intervalMs: 1000,
            args: { days: 7, region: "eu" },
        });
        const listing = await gateway.listing([]);
        expect(JSON.parse(text(listing.entries.get("schedules/weekly.json")?.content))).toMatchObject({
            args: { days: 7, region: "eu" },
        });
        const one = await gateway.entry({ kind: ItemKind.SCHEDULE, name: "weekly" });
        expect(JSON.parse(text(one?.content))).toMatchObject({ args: { days: 7, region: "eu" } });
    });

    test("indexes come from the project's stats, and a collection without indexes has no file", async () => {
        remote.indexes.set("orders", ["status", "customerId"]);
        remote.indexes.set("script_runs", ["startedAt"]);
        remote.indexes.set("plain", []);
        const listing = await gateway.listing([]);
        const indexes = [...listing.entries.keys()].filter((path) => path.endsWith("/indexes.json"));
        expect(indexes).toEqual(["collections/orders/indexes.json"]);
        const entry = listing.entries.get("collections/orders/indexes.json");
        expect(text(entry?.content)).toBe('[\n    "customerId",\n    "status"\n]\n');
        expect(entry?.version).toBe(contentVersion(entry?.content ?? new Uint8Array()));
        expect(remote.calls.filter((call) => call === "GET_PROJECT_STATS")).toHaveLength(1);
        const one = await gateway.entry({ kind: ItemKind.INDEXES, name: "indexes", collection: "orders" });
        expect(one?.version).toBe(entry?.version);
        expect(await gateway.entry({ kind: ItemKind.INDEXES, name: "indexes", collection: "plain" })).toBeUndefined();
    });

    test("a forbidden group is reported instead of failing the listing", async () => {
        remote.entrypoints$.forbidden = true;
        remote.schemasForbidden = true;
        const listing = await gateway.listing([]);
        expect([...listing.forbidden].sort()).toEqual([ItemKind.ENTRYPOINT, ItemKind.SCHEMA]);
        expect(listing.entries.has("procedures/getOrder.js")).toBe(true);
    });

    test("with scripting disabled every script kind is forbidden", async () => {
        remote.procedures$.forbidden = true;
        remote.entrypoints$.forbidden = true;
        const listing = await gateway.listing([]);
        expect([...listing.forbidden]).toEqual(
            expect.arrayContaining([
                ItemKind.PROCEDURE,
                ItemKind.ENTRYPOINT,
                ItemKind.MIDDLEWARE,
                ItemKind.SCHEDULE,
                ItemKind.TRIGGER,
            ]),
        );
    });

    test("any other failure is not hidden", async () => {
        remote.schemasForbidden = false;
        remote.listCollections = () => Promise.reject(new MppError("boom", { rawCode: "500-1" }));
        await expect(gateway.listing([])).rejects.toThrow("boom");
    });
});

describe("one item", () => {
    test.each([
        [{ kind: ItemKind.PROCEDURE, name: "getOrder" }, 4],
        [{ kind: ItemKind.ENTRYPOINT, name: "getOrder" }, 2],
        [{ kind: ItemKind.MIDDLEWARE, name: "auth" }, 1],
        [{ kind: ItemKind.STATIC_MOUNT, name: "site" }, 1],
        [{ kind: ItemKind.SCHEDULE, name: "nightly" }, 1],
        [{ kind: ItemKind.TRIGGER, name: "audit", collection: "orders" }, 1],
        [{ kind: ItemKind.FILE, name: "/public/index.html" }, "101"],
    ])("%o has version %s", async (item, version) => {
        expect((await gateway.entry(item))?.version).toBe(version);
    });

    test("schemas and documents are versioned by their content, and absent items are undefined", async () => {
        const schema = await gateway.entry({ kind: ItemKind.SCHEMA, name: "schema", collection: "orders" });
        expect(String(schema?.version)).toMatch(/^sha:/);
        expect(await gateway.entry({ kind: ItemKind.SCHEMA, name: "schema", collection: "plain" })).toBeUndefined();
        expect(await gateway.entry({ kind: ItemKind.DOCUMENT, name: "nope", collection: "orders" })).toBeUndefined();
        expect(await gateway.entry({ kind: ItemKind.FILE, name: "/missing" })).toBeUndefined();
        expect(await gateway.entry({ kind: ItemKind.PROCEDURE, name: "missing" })).toBeUndefined();
    });

    test("read returns the content, or undefined when absent", async () => {
        expect(text(await gateway.read({ kind: ItemKind.FILE, name: "/public/index.html" }))).toBe("<h1>hi</h1>");
        expect(await gateway.read({ kind: ItemKind.FILE, name: "/missing" })).toBeUndefined();
        expect(text(await gateway.read({ kind: ItemKind.DOCUMENT, name: "o1", collection: "orders" }))).toContain(
            '"total": 3',
        );
    });

    test("a file read failure other than absence is not hidden", async () => {
        const files = remote.files() as Record<string, unknown>;
        remote.files = () => ({
            ...files,
            read: () => Promise.reject(new ForbiddenError("no", { rawCode: "403-1" })),
            stat: () => Promise.reject(new ForbiddenError("no", { rawCode: "403-1" })),
        });
        await expect(gateway.read({ kind: ItemKind.FILE, name: "/x" })).rejects.toBeInstanceOf(ForbiddenError);
        await expect(gateway.entry({ kind: ItemKind.FILE, name: "/x" })).rejects.toBeInstanceOf(ForbiddenError);
    });
});

describe("write", () => {
    test("a procedure keeps its description and enabled flag and sends ifVersion", async () => {
        const version = await gateway.write(
            { kind: ItemKind.PROCEDURE, name: "getOrder" },
            bytesOf("return 2;"),
            { version: 4, hash: "" },
            undefined,
        );
        expect(version).toBe(5);
        expect(remote.procedures$.saved.at(-1)).toMatchObject({
            name: "getOrder",
            source: "return 2;",
            ifVersion: 4,
            description: "orders",
            enabled: false,
        });
    });

    test("a new procedure sends ifVersion 0 and a stale one conflicts", async () => {
        await gateway.write({ kind: ItemKind.PROCEDURE, name: "fresh" }, bytesOf("return 0;"), undefined, {});
        expect(remote.procedures$.saved.at(-1)).toMatchObject({ ifVersion: 0 });
        expect(remote.procedures$.saved.at(-1)).not.toHaveProperty("description");
        await expect(
            gateway.write(
                { kind: ItemKind.PROCEDURE, name: "getOrder" },
                bytesOf("x"),
                { version: 1, hash: "" },
                undefined,
            ),
        ).rejects.toBeInstanceOf(ConflictError);
    });

    test.each([
        [
            { kind: ItemKind.ENTRYPOINT, name: "getOrder" },
            '{"method":"POST","path":"/o","procedureName":"getOrder"}',
            2,
            3,
        ],
        [{ kind: ItemKind.MIDDLEWARE, name: "auth" }, '{"phase":"EGRESS","procedureName":"getOrder"}', 1, 2],
        [{ kind: ItemKind.STATIC_MOUNT, name: "site" }, '{"pathPrefix":"/app","directory":"/public"}', 1, 2],
        [{ kind: ItemKind.SCHEDULE, name: "nightly" }, '{"procedureName":"getOrder","cron":"0 0 * * *"}', 1, 2],
        [
            { kind: ItemKind.TRIGGER, name: "audit", collection: "orders" },
            '{"procedureName":"getOrder","events":["DELETED"]}',
            1,
            2,
        ],
    ])("%o is saved with ifVersion", async (item, body, base, expected) => {
        expect(await gateway.write(item, bytesOf(body), { version: base, hash: "" }, undefined)).toBe(expected);
    });

    test("an invalid definition is a codec error before anything is sent", async () => {
        await expect(
            gateway.write({ kind: ItemKind.STATIC_MOUNT, name: "site" }, bytesOf("{}"), undefined, undefined),
        ).rejects.toBeInstanceOf(CodecError);
    });

    test("a schema is written only while the server still has the synced one", async () => {
        const item = { kind: ItemKind.SCHEMA, name: "schema", collection: "orders" };
        const current = await gateway.entry(item);
        const base = { version: current?.version ?? "", hash: "" };
        const version = await gateway.write(item, bytesOf('{"type":"object","required":["a"]}'), base, undefined);
        expect(remote.schemas.get("orders")).toEqual({ type: "object", required: ["a"] });
        expect(version).not.toBe(base.version);
        await expect(gateway.write(item, bytesOf("{}"), base, undefined)).rejects.toBeInstanceOf(RemoteChangedError);
        const fresh = { kind: ItemKind.SCHEMA, name: "schema", collection: "plain" };
        expect(String(await gateway.write(fresh, bytesOf("{}"), undefined, undefined))).toMatch(/^sha:/);
    });

    test("a document inserts when new, saves when synced, and conflicts when changed meanwhile", async () => {
        const fresh = { kind: ItemKind.DOCUMENT, name: "o2", collection: "orders" };
        const inserted = await gateway.write(fresh, bytesOf('{"total":1}'), undefined, undefined);
        expect(remote.documents.get("orders")?.get("o2")).toEqual({ _id: "o2", total: 1 });
        await gateway.write(fresh, bytesOf('{"total":2}'), { version: inserted, hash: "" }, undefined);
        expect(remote.documents.get("orders")?.get("o2")).toEqual({ _id: "o2", total: 2 });
        await expect(
            gateway.write(fresh, bytesOf('{"total":3}'), { version: inserted, hash: "" }, undefined),
        ).rejects.toBeInstanceOf(RemoteChangedError);
        await expect(
            gateway.write(
                { kind: ItemKind.DOCUMENT, name: "o1", collection: "orders" },
                bytesOf("{}"),
                undefined,
                undefined,
            ),
        ).rejects.toBeInstanceOf(RemoteChangedError);
    });

    test("a document of a missing collection is absent, and a missing project is still a failure", async () => {
        const item = { kind: ItemKind.DOCUMENT, name: "i1", collection: "invoices" };
        expect(await gateway.read(item)).toBeUndefined();
        expect((await gateway.listing([item])).entries.has("data/invoices/i1.json")).toBe(false);
        const missing = new NotFoundError("Project not found", { rawCode: "404-4" });
        remote.collection = () => ({ findById: () => Promise.reject(missing) });
        await expect(gateway.read(item)).rejects.toBe(missing);
    });

    test("a document deleted right after its write has an empty version", async () => {
        const item = { kind: ItemKind.DOCUMENT, name: "gone", collection: "orders" };
        const documents = remote.documents.get("orders");
        const collection = remote.collection("orders") as Record<string, unknown>;
        remote.collection = () => ({
            ...collection,
            insert: () => Promise.resolve({ id: "gone", inserted: true }),
            findById: (id: string) => Promise.resolve(documents?.get(id)),
        });
        expect(await gateway.write(item, bytesOf("{}"), undefined, undefined)).toBe("");
    });

    test("a small file is written with ifVersion, a new one with 0", async () => {
        const item = { kind: ItemKind.FILE, name: "/public/index.html" };
        const version = await gateway.write(item, bytesOf("<h1>new</h1>"), { version: "101", hash: "" }, undefined);
        expect(text(remote.files$.get("/public/index.html")?.content)).toBe("<h1>new</h1>");
        await expect(gateway.write(item, bytesOf("x"), { version: "101", hash: "" }, undefined)).rejects.toBeInstanceOf(
            ConflictError,
        );
        await expect(
            gateway.write({ kind: ItemKind.FILE, name: "/public/index.html" }, bytesOf("x"), undefined, undefined),
        ).rejects.toBeInstanceOf(ConflictError);
        expect(version).not.toBe("101");
    });

    test("a large file is uploaded after a stat shows it unchanged", async () => {
        const large = new Uint8Array(UPLOAD_THRESHOLD_BYTES + 1).fill(65);
        const item = { kind: ItemKind.FILE, name: "/big.bin" };
        const first = await gateway.write(item, large, undefined, undefined);
        expect(remote.calls).toContain("UPLOAD /big.bin");
        await expect(gateway.write(item, large, undefined, undefined)).rejects.toBeInstanceOf(RemoteChangedError);
        expect(await gateway.write(item, large, { version: first, hash: "" }, undefined)).not.toBe(first);
    });
});

describe("remove", () => {
    test.each([
        [{ kind: ItemKind.PROCEDURE, name: "getOrder" }, () => remote.procedures$.rows.has("getOrder")],
        [{ kind: ItemKind.ENTRYPOINT, name: "getOrder" }, () => remote.entrypoints$.rows.has("getOrder")],
        [{ kind: ItemKind.MIDDLEWARE, name: "auth" }, () => remote.middlewares$.rows.has("auth")],
        [{ kind: ItemKind.STATIC_MOUNT, name: "site" }, () => remote.staticMounts$.rows.has("site")],
        [{ kind: ItemKind.SCHEDULE, name: "nightly" }, () => remote.schedules$.rows.has("nightly")],
        [{ kind: ItemKind.TRIGGER, name: "audit", collection: "orders" }, () => remote.triggers$.rows.has("audit")],
        [{ kind: ItemKind.SCHEMA, name: "schema", collection: "orders" }, () => remote.schemas.has("orders")],
        [
            { kind: ItemKind.INDEXES, name: "indexes", collection: "orders" },
            () => (remote.indexes.get("orders")?.length ?? 0) > 0,
        ],
        [
            { kind: ItemKind.DOCUMENT, name: "o1", collection: "orders" },
            () => remote.documents.get("orders")?.has("o1") === true,
        ],
        [{ kind: ItemKind.FILE, name: "/public/index.html" }, () => remote.files$.has("/public/index.html")],
    ])("%o is deleted", async (item, exists) => {
        expect(exists()).toBe(true);
        await gateway.remove(item);
        expect(exists()).toBe(false);
    });

    test("the gateway names its project", () => {
        expect(gateway.project).toBe("shop");
    });
});
