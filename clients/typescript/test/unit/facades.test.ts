import { describe, expect, test } from "vitest";
import {
    Admin,
    EntrypointMethod,
    Project,
    field,
    LocalTime,
    MappingError,
    NotFoundError,
    TriggerRunDecision,
    Update,
} from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { RecordingChannel, recordingContext } from "../support/recording-channel.js";

function setup(reply: (request: JsonObject) => JsonObject) {
    const channel = new RecordingChannel();
    channel.replies = (request) => ({ type: request.type ?? null, status: "OK", ...reply(request) });
    const context = recordingContext(channel);
    const shop = new Project(context, "shop");
    return { channel, shop, orders: shop.collection("orders"), admin: new Admin(context) };
}

describe("collection replies", () => {
    test("save and bulkSave report what the server did", async () => {
        const { orders } = setup((request) =>
            request.type === "SAVE" ? { _id: "o-9", inserted: true } : { insertedIds: ["a"], updatedIds: ["b"] },
        );
        expect(await orders.save({ total: 1 })).toEqual({ id: "o-9", inserted: true });
        expect(await orders.bulkSave([{ _id: "a" }, { _id: "b" }])).toEqual({ insertedIds: ["a"], updatedIds: ["b"] });
        expect([orders.projectName, orders.name]).toEqual(["shop", "orders"]);
    });

    test("bulkInsert sends the bulk frame with failOnUpdate and bulkSave does not", async () => {
        const { orders, channel } = setup(() => ({ insertedIds: ["a", "b"], updatedIds: [] }));
        expect(await orders.bulkInsert([{ _id: "a" }, { _id: "b" }])).toEqual({
            insertedIds: ["a", "b"],
            updatedIds: [],
        });
        await orders.bulkSave([{ _id: "a" }]);
        expect(channel.requests.map((request) => request.failOnUpdate)).toEqual([true, undefined]);
        await expect(orders.bulkInsert([{ _id: "" }])).rejects.toThrow(/invalid _id/);
    });

    test("insert sends the save frame with failOnUpdate and decodes the reply like save", async () => {
        const { orders, channel } = setup(() => ({ _id: "o-3", inserted: true }));
        expect(await orders.insert({ _id: "o-3", status: "new" })).toEqual({ id: "o-3", inserted: true });
        expect(channel.requests[0]).toEqual({
            type: "SAVE",
            project: "shop",
            collection: "orders",
            failOnUpdate: true,
            document: { _id: "o-3", status: "new" },
        });
        const { orders: silent } = setup(() => ({}));
        expect(await silent.insert({ status: "new" })).toEqual({ id: undefined, inserted: false });
    });

    test("deleteWhere sends the filter as the condition and answers the deleted count", async () => {
        const { orders, channel } = setup(() => ({ deletedCount: 3 }));
        expect(await orders.deleteWhere(field("status").eq("archived"))).toBe(3);
        expect(channel.requests[0]).toMatchObject({
            type: "DELETE",
            condition: { fieldOperatorType: "EQUALS", field: "status", value: "archived" },
        });
        const { orders: silent } = setup(() => ({}));
        expect(await silent.deleteWhere(field("status").eq("archived"))).toBe(0);
    });

    test("updateWhere sends the filter as the condition and the fields as the document", async () => {
        const { orders, channel } = setup(() => ({ updatedCount: 2 }));
        expect(await orders.updateWhere(field("status").eq("pending"), { status: "expired" })).toBe(2);
        expect(channel.requests[0]).toEqual({
            type: "SAVE",
            project: "shop",
            collection: "orders",
            condition: { fieldOperatorType: "EQUALS", field: "status", value: "pending" },
            document: { status: "expired" },
        });
        const { orders: silent } = setup(() => ({}));
        expect(await silent.updateWhere(field("status").eq("pending"), { status: "expired" })).toBe(0);
    });

    test("update sends the condition with the changes and answers the updated count", async () => {
        const { orders, channel } = setup(() => ({ updatedCount: 2 }));
        const opensAt = LocalTime.of(9, 30);
        expect(
            await orders.update(field("status").eq("pending"), Update.set("opensAt", opensAt).set("note", null)),
        ).toBe(2);
        expect(channel.requests[0]).toEqual({
            type: "SAVE",
            project: "shop",
            collection: "orders",
            condition: { fieldOperatorType: "EQUALS", field: "status", value: "pending" },
            set: [
                { field: "opensAt", value: "#time(09:30)" },
                { field: "note", value: null },
            ],
        });
        const { orders: silent } = setup(() => ({}));
        expect(await silent.update(field("status").eq("pending"), Update.unset("note"))).toBe(0);
    });

    test("updateById sends the _id with the changes and lets 404-2 through", async () => {
        const { orders, channel } = setup(() => ({ updatedCount: 1 }));
        await orders.updateById("o-1", Update.unset("note"));
        expect(channel.requests[0]).toEqual({
            type: "SAVE",
            project: "shop",
            collection: "orders",
            _id: "o-1",
            unset: ["note"],
        });
        const { orders: missing } = setup(() => ({ status: "NOT_FOUND", errorCode: "404-2" }));
        const refused = missing.updateById("o-1", Update.increment("views", 1));
        await expect(refused).rejects.toBeInstanceOf(NotFoundError);
        await expect(refused).rejects.toMatchObject({ rawCode: "404-2" });
    });

    test("changes that are not an Update, or hold a value without a JSON form, are never sent", async () => {
        const { orders, channel } = setup(() => ({}));
        const plain = { set: [] } as unknown as Update;
        await expect(orders.update(field("a").eq(1), plain)).rejects.toThrow(TypeError);
        await expect(orders.updateById("o-1", plain)).rejects.toThrow(/must be an Update/);
        await expect(orders.updateById("o-1", Update.increment("views", Number.NaN))).rejects.toThrow(MappingError);
        await expect(orders.updateById("o-1", Update.set("meta.big", 2 ** 60))).rejects.toThrow(/'meta.big'/);
        expect(channel.requests).toEqual([]);
    });

    test("an invalid _id is refused before it is sent", async () => {
        const { orders, channel } = setup(() => ({}));
        await expect(orders.save({ _id: "a b" })).rejects.toThrow(/invalid _id/);
        await expect(orders.bulkSave([{ _id: "" }])).rejects.toThrow(/invalid _id/);
        await expect(orders.findById("no spaces")).rejects.toThrow(/invalid _id/);
        await expect(orders.delete("")).rejects.toThrow(/invalid _id/);
        await expect(orders.updateById("a b", Update.unset("note"))).rejects.toThrow(/invalid _id/);
        expect(channel.requests).toEqual([]);
    });

    test("findById decodes custom values and answers undefined only for 404-2", async () => {
        const channel = new RecordingChannel();
        const orders = new Project(recordingContext(channel), "shop").collection("orders");
        channel.replies = () => ({ status: "OK", document: { _id: "o-1", opensAt: "#time(09:30)" } });
        expect(await orders.findById("o-1")).toEqual({ _id: "o-1", opensAt: LocalTime.of(9, 30) });
        channel.replies = () => ({ status: "OK" });
        expect(await orders.findById("o-1")).toBeUndefined();
        channel.replies = () => ({ status: "NOT_FOUND", errorCode: "404-2" });
        expect(await orders.findById("o-1")).toBeUndefined();
        channel.replies = () => ({ status: "NOT_FOUND", errorCode: "404-11" });
        await expect(orders.findById("o-1")).rejects.toBeInstanceOf(NotFoundError);
    });

    test("a codec maps both ways", async () => {
        const channel = new RecordingChannel();
        channel.replies = () => ({ status: "OK", document: { _id: "o-1", cents: 250 } });
        const orders = new Project(recordingContext(channel), "shop").collection("orders", {
            encode: (order: { id: string; price: number }) => ({ _id: order.id, cents: order.price * 100 }),
            decode: (document) => ({ id: document._id as string, price: Number(document.cents) / 100 }),
        });
        await orders.save({ id: "o-1", price: 2.5 });
        expect(channel.last().document).toEqual({ _id: "o-1", cents: 250 });
        expect(await orders.findById("o-1")).toEqual({ id: "o-1", price: 2.5 });
    });

    test("a Date is stored through the temporal zone", async () => {
        const channel = new RecordingChannel();
        const orders = new Project(recordingContext(channel, "UTC"), "shop").collection<{ at: Date }>("orders");
        await orders.save({ at: new Date(Date.UTC(2024, 0, 1, 10, 0)) });
        expect(channel.last().document).toEqual({ at: "#datetime(2024-01-01T10:00)" });
    });

    test("indexes report what they rebuilt", async () => {
        const { orders } = setup(() => ({ rebuiltFields: ["email"], primaryKeyEntryCount: 10 }));
        expect(await orders.indexes().reindex()).toEqual({
            rebuiltFields: ["email"],
            primaryKeyEntryCount: 10,
            unversionedEntryCount: undefined,
        });
        expect((await orders.indexes().reindexPrimaryKey()).primaryKeyEntryCount).toBe(10);
    });

    test("text indexes are named by their field and rebuilt with it", async () => {
        const { channel, orders } = setup(() => ({ rebuiltFields: ["title"] }));
        await orders.indexes().createText("title");
        await orders.indexes().dropText("title");
        expect((await orders.indexes().reindex("title")).rebuiltFields).toEqual(["title"]);
        expect(channel.requests.map(({ type, field, fields, text }) => ({ type, field, fields, text }))).toEqual([
            { type: "CREATE_INDEX", field: "title", fields: undefined, text: true },
            { type: "DROP_INDEX", field: "title", fields: undefined, text: true },
            { type: "REINDEX", field: undefined, fields: ["title"], text: undefined },
        ]);
    });

    test("schema returns warnings, the schema, or undefined when there is none", async () => {
        const channel = new RecordingChannel();
        const orders = new Project(recordingContext(channel), "shop").collection("orders");
        channel.replies = () => ({ status: "OK", warnings: ["w"], schema: { type: "object" } });
        expect(await orders.schema().save({ type: "object" })).toEqual(["w"]);
        expect(await orders.schema().get()).toEqual({ type: "object" });
        channel.replies = () => ({ status: "NOT_FOUND", errorCode: "404-8" });
        expect(await orders.schema().get()).toBeUndefined();
        channel.replies = () => ({ status: "FORBIDDEN", errorCode: "403-1" });
        await expect(orders.schema().get()).rejects.toThrow(/403-1/);
    });
});

describe("scripting replies", () => {
    test("procedures and schedules decode versions, lists and results", async () => {
        const { shop } = setup((request) => {
            switch (request.type) {
                case "LIST_PROCEDURES":
                    return { procedures: [{ name: "p", version: 1, enabled: false, source: "x" }] };
                case "LIST_SCHEDULES":
                    return { schedules: [{ name: "s", procedureName: "p", cron: "* * * * *", nextRunAt: 5 }] };
                case "CALL_PROCEDURE":
                case "RUN_SCRIPT":
                    return { result: { at: "#time(09:30)" }, logs: ["l"], runId: "r1" };
                case "LIST_TRIGGERS":
                    return { triggers: [{ name: "t", collection: "orders" }] };
                case "LIST_COLLECTIONS":
                    return { collections: ["orders"] };
                case "GET_PROJECT_STATS":
                    return { stats: { size: 1 } };
                default:
                    return { version: 4 };
            }
        });
        expect(await shop.procedures().save({ name: "p", source: "x" })).toBe(4);
        expect((await shop.procedures().list())[0]).toMatchObject({ name: "p", enabled: false, source: "x" });
        expect(await shop.procedures().call("p")).toEqual({
            value: { at: LocalTime.of(9, 30) },
            logs: ["l"],
            logsTruncated: false,
            runId: "r1",
        });
        expect(await shop.schedules().save({ name: "s", procedureName: "p", intervalMs: 5 })).toBe(4);
        expect((await shop.schedules().list())[0]).toMatchObject({
            cron: "* * * * *",
            nextRunAt: 5,
            intervalMs: undefined,
        });
        expect((await shop.runScript("x")).runId).toBe("r1");
        expect((await shop.listTriggers())[0]?.collection).toBe("orders");
        expect(await shop.listCollections()).toEqual(["orders"]);
        expect(await shop.stats()).toEqual({ size: 1 });
        await shop.procedures().delete("p");
        await shop.schedules().delete("s");
        await shop.create();
        await shop.drop();
    });

    test("a script with no result has an undefined value, and stats default to empty", async () => {
        const { shop } = setup(() => ({}));
        expect((await shop.runScript("x")).value).toBeUndefined();
        expect(await shop.stats()).toEqual({});
        expect(await shop.procedures().save({ name: "p", source: "x" })).toBe(0);
        expect(await shop.schedules().save({ name: "s", procedureName: "p", cron: "x" })).toBe(0);
    });

    test("a schedule needs exactly one of cron and intervalMs", async () => {
        const { shop } = setup(() => ({}));
        await expect(shop.schedules().save({ name: "s", procedureName: "p" })).rejects.toThrow(/exactly one/);
        await expect(
            shop.schedules().save({ name: "s", procedureName: "p", cron: "x", intervalMs: 1 }),
        ).rejects.toThrow(/exactly one/);
    });
});

describe("entrypoint replies", () => {
    const byName = { name: "ping", method: EntrypointMethod.GET, path: "/ping", procedureName: "noop" } as const;

    test("entrypoints decode saves and lists", async () => {
        const full = {
            name: "getOrder",
            method: "GET",
            path: "/orders/{id}",
            url: "/shop/orders/{id}",
            procedureName: "getOrder",
            timeoutMs: 5000,
            enabled: false,
            live: true,
            version: 3,
            definer: "alice",
            description: "Order by id",
            disabledReason: "definer deleted",
        };
        const sparse = { name: "ping" };
        const { shop, channel } = setup((request) =>
            request.type === "LIST_ENTRYPOINTS"
                ? { entrypoints: [full, sparse] }
                : request.type === "SAVE_ENTRYPOINT"
                  ? { version: 2, procedureVersion: 5 }
                  : {},
        );
        expect(await shop.entrypoints().save(byName)).toEqual({ version: 2, procedureVersion: 5 });
        expect(await shop.entrypoints().list()).toEqual([
            { ...full, raw: full },
            {
                name: "ping",
                method: "",
                path: "",
                url: "",
                procedureName: "",
                timeoutMs: 0,
                enabled: true,
                live: false,
                version: 0,
                definer: undefined,
                description: undefined,
                disabledReason: undefined,
                raw: sparse,
            },
        ]);
        await shop.entrypoints().delete("ping");
        expect(channel.requests.at(-1)).toEqual({ type: "DELETE_ENTRYPOINT", project: "shop", name: "ping" });
    });

    test("an empty save reply gives version 0", async () => {
        const { shop } = setup(() => ({}));
        expect(await shop.entrypoints().save(byName)).toEqual({ version: 0, procedureVersion: 0 });
    });

    test("an entrypoint needs exactly one of procedureName and procedure", async () => {
        const { shop, channel } = setup(() => ({}));
        const procedure = { name: "noop", source: "return 0;" };
        await expect(
            shop.entrypoints().save({ name: "ping", method: EntrypointMethod.GET, path: "/ping" }),
        ).rejects.toThrow(/exactly one of procedureName and procedure/);
        await expect(shop.entrypoints().save({ ...byName, procedure })).rejects.toThrow(
            /exactly one of procedureName and procedure/,
        );
        expect(channel.requests).toEqual([]);
    });

    test("an inline procedure sends its own ifVersion, not the entrypoint's", async () => {
        const { shop, channel } = setup(() => ({}));
        await shop.entrypoints().save({
            name: "echo",
            method: EntrypointMethod.POST,
            path: "/echo",
            procedure: { name: "echo", source: "return 0;", ifVersion: 0 },
        });
        expect(channel.requests[0]?.procedure).toEqual({ name: "echo", source: "return 0;", ifVersion: 0 });
        expect(channel.requests[0]?.ifVersion).toBeUndefined();
    });
});

describe("admin replies", () => {
    test("users decode and an empty listing is a 404 on the wire", async () => {
        const channel = new RecordingChannel();
        const admin = new Admin(recordingContext(channel));
        channel.replies = () => ({
            status: "OK",
            users: [{ _id: "bob", admin: true, projectPermissions: { shop: "READ" }, ownedProjects: ["shop"] }],
        });
        expect(await admin.users().list()).toEqual([
            {
                username: "bob",
                admin: true,
                globalPermissions: [],
                projectPermissions: { shop: "READ" },
                collectionPermissions: {},
                scriptPermissions: {},
                ownedProjects: ["shop"],
                raw: { _id: "bob", admin: true, projectPermissions: { shop: "READ" }, ownedProjects: ["shop"] },
            },
        ]);
        channel.replies = () => ({ status: "NOT_FOUND", errorCode: "404-5" });
        expect(await admin.users().list()).toEqual([]);
        channel.replies = () => ({ status: "NOT_FOUND", errorCode: "404-3" });
        expect(await admin.users().list()).toEqual([]);
        channel.replies = () => ({ status: "NOT_FOUND", errorCode: "404-1" });
        await expect(admin.users().list()).rejects.toBeInstanceOf(NotFoundError);
        channel.replies = () => ({ status: "OK" });
        await admin.users().delete("bob");
        await admin.users().changePermissions("bob", {});
        expect(channel.last()).toEqual({
            type: "CHANGE_PERMISSIONS",
            username: "bob",
            admin: false,
            globalPermissions: [],
            projectPermissions: {},
            collectionPermissions: {},
            scriptPermissions: {},
        });
    });

    test("transactions, scripts and trigger runs decode their rows", async () => {
        const { admin } = setup((request) => {
            switch (request.type) {
                case "LIST_TRANSACTIONS":
                    return { transactions: [{ transactionId: "d", participants: ["n1"], ageMs: 4 }] };
                case "LIST_SCRIPT_RUNS":
                    return { runs: [{ runId: "r", kind: "RUN_SCRIPT", ageMs: 2, nodeId: "n1" }] };
                case "CANCEL_SCRIPT_RUN":
                    return { cancelled: true };
                case "CLOSE_LIVE_STREAMS":
                    return { closedCount: 12 };
                case "LIST_TRIGGER_RUNS":
                    return {
                        runs: [
                            {
                                triggerRunId: "t",
                                status: "DEAD_LETTERED",
                                triggerName: "audit",
                                procedureName: "p",
                                attempts: 3,
                                lastError: "boom",
                            },
                        ],
                    };
                default:
                    return { resolved: true };
            }
        });
        expect((await admin.transactions().list())[0]).toMatchObject({
            transactionId: "d",
            coordinator: undefined,
            coordinatorReachable: false,
            participants: ["n1"],
            ageMs: 4,
        });
        expect((await admin.scriptRuns().list())[0]).toMatchObject({ runId: "r", nodeId: "n1", project: undefined });
        expect(await admin.scriptRuns().cancel("r")).toBe(true);
        expect(await admin.scriptRuns().closeLiveStreams()).toBe(12);
        expect((await admin.triggerRuns().list())[0]).toMatchObject({
            triggerRunId: "t",
            status: "DEAD_LETTERED",
            triggerName: "audit",
            procedureName: "p",
            attempts: 3,
            lastError: "boom",
        });
        expect(await admin.triggerRuns().resolve("t", TriggerRunDecision.REPLAY)).toBe(true);
    });

    test("missing flags read as false", async () => {
        const { admin } = setup(() => ({}));
        expect(await admin.scriptRuns().cancel("r")).toBe(false);
        expect(await admin.triggerRuns().resolve("t", TriggerRunDecision.DISCARD)).toBe(false);
        expect(await admin.transactions().list()).toEqual([]);
    });
});
