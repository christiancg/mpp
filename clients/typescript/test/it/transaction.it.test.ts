import { beforeAll, describe, expect, test } from "vitest";
import {
    type Collection,
    type Document,
    field,
    MppClient,
    NotFoundError,
    type Stored,
    Update,
} from "../../src/index.js";
import { serverIt } from "./server-it.js";

const it = serverIt({ transactionIdleTimeoutMs: "4000" });
let accounts: Collection<Document, Stored<Document>>;

beforeAll(async () => {
    const project = it.client.project("tx_it");
    await project.create();
    await project.collection("accounts").create();
    await project.collection("ledger").create();
    accounts = project.collection("accounts");
});

describe("transactions", () => {
    test("a commit is visible to others and reads inside see their own writes", async () => {
        const seen = await it.client.transaction(async (transaction) => {
            const inside = transaction.collection("tx_it", "accounts");
            await inside.save({ _id: "a1", balance: 100 });
            await inside.bulkSave([{ _id: "a2", balance: 50 }]);
            expect(await accounts.findById("a1", { dirtyRead: true })).toBeUndefined();
            expect(await inside.query().filter(field("_id").eq("a2")).count()).toBe(1);
            return (await inside.findById("a1"))?.balance;
        });
        expect(seen).toBe(100);
        expect(await accounts.findById("a1")).toBeDefined();
        expect(await accounts.findById("a2")).toBeDefined();
    });

    test("a rollback and a failing body leave nothing", async () => {
        {
            await using transaction = await it.client.beginTransaction();
            await transaction.collection("tx_it", "accounts").save({ _id: "r1" });
            await transaction.rollback();
        }
        expect(await accounts.findById("r1")).toBeUndefined();
        await expect(
            it.client.transaction(async (transaction) => {
                await transaction.collection("tx_it", "accounts").save({ _id: "r2" });
                throw new Error("abort");
            }),
        ).rejects.toThrow("abort");
        expect(await accounts.findById("r2")).toBeUndefined();
        {
            await using disposed = await it.client.beginTransaction();
            await disposed.collection("tx_it", "accounts").save({ _id: "r3" });
        }
        expect(await accounts.findById("r3")).toBeUndefined();
    });

    test("updateWhere inside a transaction sees its own writes and lands on commit", async () => {
        await accounts.save({ _id: "u1", tier: "basic", balance: 5 });
        const updated = await it.client.transaction(async (transaction) => {
            const inside = transaction.collection("tx_it", "accounts");
            await inside.save({ _id: "u2", tier: "basic", balance: 7 });
            const count = await inside.updateWhere(field("tier").eq("basic"), { tier: "gold" });
            expect((await accounts.findById("u1", { dirtyRead: true }))?.tier).toBe("basic");
            return count;
        });
        expect(updated).toBe(2);
        expect(await accounts.findById("u1")).toEqual({ _id: "u1", tier: "gold", balance: 5 });
        expect(await accounts.findById("u2")).toEqual({ _id: "u2", tier: "gold", balance: 7 });
    });

    test("update and updateById inside a transaction add up and land on commit", async () => {
        await accounts.save({ _id: "n1", tag: "count", balance: 5 });
        const updated = await it.client.transaction(async (transaction) => {
            const inside = transaction.collection("tx_it", "accounts");
            await inside.save({ _id: "n2", tag: "count", balance: "text" });
            await expect(inside.updateById("n2", Update.increment("balance", 1))).rejects.toMatchObject({
                rawCode: "400-60",
            });
            await expect(inside.updateById("n-none", Update.unset("tag"))).rejects.toBeInstanceOf(NotFoundError);
            await inside.updateById("n2", Update.set("balance", 7));
            await inside.updateById("n1", Update.increment("balance", 1));
            const count = await inside.update(field("tag").eq("count"), Update.increment("balance", 1).unset("tag"));
            expect(await inside.update(field("tag").eq("count"), Update.unset("balance"))).toBe(0);
            expect((await accounts.findById("n1", { dirtyRead: true }))?.balance).toBe(5);
            return count;
        });
        expect(updated).toBe(2);
        expect(await accounts.findById("n1")).toEqual({ _id: "n1", balance: 7 });
        expect(await accounts.findById("n2")).toEqual({ _id: "n2", balance: 8 });
    });

    test("a rollback discards update and updateById", async () => {
        await accounts.save({ _id: "nr1", balance: 5 });
        const transaction = await it.client.beginTransaction();
        const inside = transaction.collection("tx_it", "accounts");
        await inside.updateById("nr1", Update.increment("balance", 1));
        expect(await inside.update(field("_id").eq("nr1"), Update.copy("previous", "balance"))).toBe(1);
        expect(await inside.findById("nr1")).toEqual({ _id: "nr1", balance: 6, previous: 6 });
        await transaction.rollback();
        expect(await accounts.findById("nr1")).toEqual({ _id: "nr1", balance: 5 });
    });

    test("insert inside a transaction refuses a committed _id and keeps the transaction's other writes", async () => {
        await accounts.save({ _id: "i1", balance: 1 });
        await accounts.save({ _id: "i2", balance: 2 });
        await it.client.transaction(async (transaction) => {
            const inside = transaction.collection("tx_it", "accounts");
            await inside.save({ _id: "i3", balance: 3 });
            await expect(inside.insert({ _id: "i1", balance: 10 })).rejects.toMatchObject({ rawCode: "409-18" });
            await inside.delete("i2");
            expect(await inside.insert({ _id: "i2", balance: 20 })).toEqual({ id: "i2", inserted: true });
        });
        expect(await accounts.findById("i1")).toEqual({ _id: "i1", balance: 1 });
        expect(await accounts.findById("i2")).toEqual({ _id: "i2", balance: 20 });
        expect(await accounts.findById("i3")).toEqual({ _id: "i3", balance: 3 });
    });

    test("bulkInsert inside a transaction buffers nothing when one _id is taken", async () => {
        await it.client.transaction(async (transaction) => {
            const inside = transaction.collection("tx_it", "accounts");
            await inside.bulkInsert([{ _id: "ba1", balance: 1 }]);
            await expect(inside.bulkInsert([{ _id: "ba2" }, { _id: "ba1" }])).rejects.toMatchObject({
                rawCode: "409-18",
            });
        });
        expect(await accounts.findById("ba1")).toEqual({ _id: "ba1", balance: 1 });
        expect(await accounts.findById("ba2")).toBeUndefined();
    });

    test("an idle transaction is rolled back by the server", async () => {
        const transaction = await it.client.beginTransaction();
        const inside = transaction.collection("tx_it", "accounts");
        await inside.save({ _id: "idle" });
        await new Promise((resolve) => setTimeout(resolve, 6000));
        await expect(inside.save({ _id: "idle2" })).rejects.toMatchObject({ rawCode: "409-16" });
        await transaction.close().catch(() => undefined);
        expect(await accounts.findById("idle")).toBeUndefined();
    });

    test("transactions on different collections run concurrently", async () => {
        const other = await MppClient.connect(it.settings());
        try {
            await Promise.all([
                it.client.transaction((transaction) => transaction.collection("tx_it", "accounts").save({ _id: "c1" })),
                other.transaction((transaction) => transaction.collection("tx_it", "ledger").save({ _id: "l1" })),
            ]);
        } finally {
            await other.close();
        }
        expect(await accounts.findById("c1")).toBeDefined();
    });

    test("a second begin uses another connection and is independent", async () => {
        const first = await it.client.beginTransaction();
        const second = await it.client.beginTransaction();
        await first.collection("tx_it", "accounts").save({ _id: "s1" });
        await second.rollback();
        await first.commit();
        expect(await accounts.findById("s1")).toBeDefined();
    });
});
