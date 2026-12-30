import { beforeAll, describe, expect, test } from "vitest";
import {
    and,
    type Collection,
    type Document,
    field,
    MidOps,
    MppError,
    NotFoundError,
    type Stored,
    Update,
} from "../../src/index.js";
import { serverIt } from "./server-it.js";

const it = serverIt();
let orders: Collection<Document, Stored<Document>>;

beforeAll(async () => {
    const project = it.client.project("data_it");
    await project.create();
    orders = project.collection("orders");
    await orders.create();
});

describe("documents", () => {
    test("save upserts and findById reads back", async () => {
        const first = await orders.save({ _id: "o-1", status: "new", total: 10 });
        expect(first).toEqual({ id: "o-1", inserted: true });
        expect((await orders.save({ _id: "o-1", status: "paid", total: 12.5 })).inserted).toBe(false);
        expect(await orders.findById("o-1")).toEqual({ _id: "o-1", status: "paid", total: 12.5 });
        expect((await orders.findById("o-1", { dirtyRead: true }))?.status).toBe("paid");
    });

    test("a save without an id gets one, and ids are case-sensitive", async () => {
        const generated = await orders.save({ status: "new" });
        expect(await orders.findById(generated.id ?? "")).toBeDefined();
        await orders.save({ _id: "Case", v: 1 });
        expect(await orders.findById("case")).toBeUndefined();
        expect(await orders.findById("Case")).toBeDefined();
    });

    test("insert adds a new document and refuses an _id that is already stored", async () => {
        expect(await orders.insert({ _id: "i-1", status: "new" })).toEqual({ id: "i-1", inserted: true });
        const refused = orders.insert({ _id: "i-1", status: "replaced" });
        await expect(refused).rejects.toMatchObject({ rawCode: "409-18" });
        await expect(refused).rejects.toBeInstanceOf(MppError);
        expect(await orders.findById("i-1")).toEqual({ _id: "i-1", status: "new" });
        const generated = await orders.insert({ status: "fresh" });
        expect(generated.inserted).toBe(true);
        expect(await orders.findById(generated.id ?? "")).toEqual({ _id: generated.id, status: "fresh" });
    });

    test("bulkSave reports inserts and updates and refuses duplicates", async () => {
        await orders.save({ _id: "b-1", v: 1 });
        expect(
            await orders.bulkSave([
                { _id: "b-1", v: 2 },
                { _id: "b-2", v: 3 },
            ]),
        ).toEqual({
            insertedIds: ["b-2"],
            updatedIds: ["b-1"],
        });
        const refused = orders.bulkSave([{ _id: "d-1" }, { _id: "d-1" }]);
        await expect(refused).rejects.toMatchObject({ rawCode: "400-3" });
        await expect(refused).rejects.toBeInstanceOf(MppError);
    });

    test("bulkInsert stores a new batch and refuses one with a taken _id, writing nothing", async () => {
        const first = [
            { _id: "ia-1", v: 1 },
            { _id: "ia-2", v: 2 },
        ];
        expect(await orders.bulkInsert(first)).toEqual({ insertedIds: ["ia-1", "ia-2"], updatedIds: [] });
        const refused = orders.bulkInsert([{ _id: "ia-3", v: 3 }, { _id: "ia-2", v: 9 }, { v: 4 }]);
        await expect(refused).rejects.toMatchObject({ rawCode: "409-18" });
        await expect(refused).rejects.toThrow(/ia-2/);
        expect(await orders.findById("ia-3")).toBeUndefined();
        expect(await orders.findById("ia-2")).toEqual({ _id: "ia-2", v: 2 });
    });

    test("delete removes the document and a missing one is reported", async () => {
        await orders.save({ _id: "gone", v: 1 });
        await orders.delete("gone");
        expect(await orders.findById("gone")).toBeUndefined();
        await expect(orders.delete("gone")).rejects.toBeInstanceOf(NotFoundError);
    });

    test("deleteWhere removes every match and reports the count", async () => {
        await orders.bulkSave([
            { _id: "dw-1", status: "archived", total: 10 },
            { _id: "dw-2", status: "archived", total: 500 },
            { _id: "dw-3", status: "active", total: 10 },
        ]);
        expect(await orders.deleteWhere(and(field("status").eq("archived"), field("total").lt(100)))).toBe(1);
        expect(await orders.findById("dw-1")).toBeUndefined();
        expect(await orders.findById("dw-2")).toBeDefined();
        expect(await orders.findById("dw-3")).toBeDefined();
        expect(await orders.deleteWhere(field("status").eq("never"))).toBe(0);
    });

    test("updateWhere merges the fields into every match and keeps the other fields", async () => {
        await orders.bulkSave([
            { _id: "uw-1", status: "pending", total: 10, note: "keep" },
            { _id: "uw-2", status: "pending", total: 500 },
            { _id: "uw-3", status: "active", total: 10 },
        ]);
        const pendingAndSmall = and(field("status").eq("pending"), field("total").lt(100));
        expect(await orders.updateWhere(pendingAndSmall, { status: "expired", expiredBy: "sweeper" })).toBe(1);
        expect(await orders.findById("uw-1")).toEqual({
            _id: "uw-1",
            status: "expired",
            total: 10,
            note: "keep",
            expiredBy: "sweeper",
        });
        expect(await orders.findById("uw-2")).toEqual({ _id: "uw-2", status: "pending", total: 500 });
        expect(await orders.findById("uw-3")).toEqual({ _id: "uw-3", status: "active", total: 10 });
        expect(await orders.updateWhere(field("status").eq("never"), { status: "x" })).toBe(0);
        await expect(orders.updateWhere(field("status").eq("active"), { _id: "uw-9" })).rejects.toMatchObject({
            rawCode: "400-1",
        });
        expect(await orders.findById("uw-9")).toBeUndefined();
    });

    test("update sets, copies, increments and unsets fields on every match", async () => {
        await orders.bulkSave([
            { _id: "up-1", status: "listed", price: 10, stock: 2, reservedBy: "ana", meta: { views: 4, draft: true } },
            { _id: "up-2", status: "listed", price: 20, stock: 0 },
        ]);
        const inStock = and(field("status").eq("listed"), field("stock").gt(0));
        const sale = Update.set("status", "sold")
            .set("note", null)
            .copy("oldPrice", "price")
            .set("stock", MidOps.subtract("stock", 1))
            .increment("meta.views", 1)
            .increment("sales", 1)
            .unset("reservedBy", "meta.draft");
        expect(await orders.update(inStock, sale)).toBe(1);
        expect(await orders.findById("up-1")).toEqual({
            _id: "up-1",
            status: "sold",
            note: null,
            price: 10,
            oldPrice: 10,
            stock: 1,
            sales: 1,
            meta: { views: 5 },
        });
        expect(await orders.findById("up-2")).toEqual({ _id: "up-2", status: "listed", price: 20, stock: 0 });
        expect(await orders.update(field("status").eq("never"), sale)).toBe(0);
    });

    test("updateById changes one document, and concurrent increments all count", async () => {
        await orders.save({ _id: "ui-1", label: "a", draft: true });
        await orders.updateById("ui-1", Update.copy("title", "label").set("label", "b").unset("draft"));
        await Promise.all(Array.from({ length: 20 }, () => orders.updateById("ui-1", Update.increment("views", 1))));
        expect(await orders.findById("ui-1")).toEqual({ _id: "ui-1", label: "b", title: "a", views: 20 });
        const missing = orders.updateById("ui-none", Update.increment("views", 1));
        await expect(missing).rejects.toBeInstanceOf(NotFoundError);
        await expect(missing).rejects.toMatchObject({ rawCode: "404-2" });
        expect(await orders.findById("ui-none")).toBeUndefined();
    });

    test("an update that cannot be applied is refused with 400-60 and writes nothing", async () => {
        const stored = { _id: "ur-1", kind: "refusal", stock: "many", status: "new" };
        await orders.bulkSave([stored, { _id: "ur-2", kind: "refusal", stock: 1, status: "new" }]);
        const changes = Update.set("status", "sold").increment("stock", 1);
        await expect(orders.updateById("ur-1", changes)).rejects.toMatchObject({ rawCode: "400-60" });
        await expect(orders.update(field("kind").eq("refusal"), changes)).rejects.toMatchObject({ rawCode: "400-60" });
        expect(await orders.findById("ur-1")).toEqual(stored);
        expect(await orders.findById("ur-2")).toEqual({ _id: "ur-2", kind: "refusal", stock: 1, status: "new" });
    });

    test("nested values round-trip", async () => {
        const nested = {
            _id: "n-1",
            customer: { name: "Ana", tags: ["vip", "new"] },
            flags: [true, false],
            none: null,
        };
        await orders.save(nested);
        expect(await orders.findById("n-1")).toEqual(nested);
    });

    test("a write to a missing collection is refused with 404-11", async () => {
        await expect(it.client.project("data_it").collection("missing").save({ _id: "x" })).rejects.toMatchObject({
            rawCode: "404-11",
        });
    });
});
