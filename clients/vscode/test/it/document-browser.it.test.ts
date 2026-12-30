import { ForbiddenError, MppClient, type Document } from "mpp-client";
import { afterAll, beforeAll, describe, expect, test } from "vitest";
import type { BrowseForm, Condition, ConditionOperator } from "../../src/core/browser-messages.js";
import { filtered, idOf, pageOf, pipelineReplyOf, queryOf, requiredFilterOf } from "../../src/core/document-query.js";
import { explainText } from "../../src/core/explain.js";
import { pipelineSteps } from "../../src/core/query.js";
import { serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "browse_shop";
const READER = "browse_reader";
const READER_PASSWORD = "Reader-Pass-5tB8";
let reader: MppClient;

const ORDERS: Document[] = [
    { _id: "o1", status: "open", total: 5, tags: ["red", "big"], note: "quick brown fox" },
    { _id: "o2", status: "shipped", total: 12, tags: ["blue"], note: "lazy dog" },
    { _id: "o3", status: "open", total: 30, tags: [], note: "the quick answer" },
    { _id: "o4", status: "cancelled", total: 0, note: "nothing" },
    { _id: "o5", status: "open", total: "7", note: "a string total" },
    { _id: "o6", status: null, total: 1 },
    { _id: "o7", status: "shipped", total: 99, tags: ["red"] },
];

function form(conditions: Condition[], overrides: Partial<BrowseForm> = {}): BrowseForm {
    return { conditions, match: "all", sort: { field: "_id", order: "ASC" }, pageSize: 50, ...overrides };
}

function where(field: string, operator: ConditionOperator, value: string): Condition {
    return { field, operator, value };
}

async function ids(browse: BrowseForm, skip = 0, client: MppClient = it.client): Promise<string[]> {
    const rows = await queryOf(client.project(PROJECT).collection("orders").query(), browse, skip).toDocuments();
    return pageOf(rows, browse.pageSize).rows.map((row) => idOf(row));
}

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.collection("orders").create();
    await project.collection("orders").bulkSave(ORDERS);
    await project.collection("notes").create();
    await project.collection("notes").bulkSave([
        { _id: "n1", body: "quick brown fox" },
        { _id: "n2", body: "slow green turtle" },
    ]);
    await project.collection("notes").indexes().createText("body");
    await it.client
        .admin()
        .users()
        .create(READER, READER_PASSWORD, { projectPermissions: { [PROJECT]: "READ" } });
    reader = await MppClient.connect(it.settings({ credentials: { username: READER, password: READER_PASSWORD } }));
});

afterAll(async () => {
    await reader.close();
});

describe("the document browser's filter form", () => {
    test.each([
        [where("status", "=", "open"), ["o1", "o3", "o5"]],
        [where("status", "!=", "open"), ["o2", "o4", "o6", "o7"]],
        [where("total", ">", "12"), ["o3", "o7"]],
        [where("total", ">=", "12"), ["o2", "o3", "o7"]],
        [where("total", "<", "5"), ["o4", "o6"]],
        [where("total", "<=", "5"), ["o1", "o4", "o6"]],
        [where("total", "=", '"7"'), ["o5"]],
        [where("total", "=", "7"), []],
        [where("status", "in", "shipped, cancelled"), ["o2", "o4", "o7"]],
        [where("status", "not in", '["open", "shipped"]'), ["o4", "o6"]],
        [where("status", "=", "null"), ["o6"]],
        [where("tags", "contains", "red"), ["o1", "o7"]],
        [where("note", "regex", "^the"), ["o3"]],
    ])("%j matches the right documents", async (condition, expected) => {
        expect(await ids(form([condition]))).toEqual(expected);
    });

    test("all and any join conditions", async () => {
        const conditions = [where("status", "=", "open"), where("total", ">", "10")];
        expect(await ids(form(conditions))).toEqual(["o3"]);
        expect(await ids(form(conditions, { match: "any" }))).toEqual(["o1", "o2", "o3", "o5", "o7"]);
    });

    test("pages of three walk the whole collection in order, and a descending sort reverses it", async () => {
        const paged = form([], { pageSize: 3 });
        expect(await ids(paged, 0)).toEqual(["o1", "o2", "o3"]);
        expect(await ids(paged, 3)).toEqual(["o4", "o5", "o6"]);
        expect(await ids(paged, 6)).toEqual(["o7"]);
        const rows = await queryOf(it.client.project(PROJECT).collection("orders").query(), paged, 3).toDocuments();
        expect(pageOf(rows, 3).hasMore).toBe(true);
        expect(await ids(form([], { sort: { field: "_id", order: "DESC" }, pageSize: 2 }))).toEqual(["o7", "o6"]);
    });

    test("the count is the filtered total, not the page", async () => {
        const open = form([where("status", "=", "open")], { pageSize: 1 });
        expect(await filtered(it.client.project(PROJECT).collection("orders").query(), open).count()).toBe(3);
        expect(await filtered(it.client.project(PROJECT).collection("orders").query(), form([])).count()).toBe(7);
    });

    test("text search matches words through the text index", async () => {
        const notes = it.client.project(PROJECT).collection("notes");
        const rows = await queryOf(notes.query(), form([where("body", "text", "fox")]), 0).toDocuments();
        expect(rows.map((row) => row._id)).toEqual(["n1"]);
    });

    test("a reader browses with the form", async () => {
        expect(await ids(form([where("status", "=", "shipped")]), 0, reader)).toEqual(["o2", "o7"]);
    });
});

describe("pipeline mode", () => {
    const shippedCount = JSON.stringify([
        { type: "FILTER", operator: { fieldOperatorType: "EQUALS", field: "status", value: "shipped" } },
        { type: "COUNT" },
    ]);

    test("runs the steps as written and answers the grouped rows, for a reader with only READ", async () => {
        const rows = await reader
            .project(PROJECT)
            .collection("orders")
            .query()
            .raw(...pipelineSteps(shippedCount))
            .toDocuments();
        const reply = pipelineReplyOf(rows, 1);
        expect(reply.table?.columns).toEqual(["count"]);
        expect(reply.table?.cells).toEqual([["2"]]);
    });

    test("explain names the index a filter used, in both modes", async () => {
        const notes = it.client.project(PROJECT).collection("notes");
        await notes.save({ _id: "n3", body: "a", kind: "x" });
        await notes.save({ _id: "n4", body: "b", kind: "y" });
        await notes.indexes().create("kind");
        const byPipeline = await notes
            .query()
            .raw(
                ...pipelineSteps(
                    '[{"type":"FILTER","operator":{"fieldOperatorType":"EQUALS","field":"kind","value":"x"}}]',
                ),
            )
            .analyze();
        expect(byPipeline.analysis.indexesUsed).toEqual(["kind"]);
        const byForm = await queryOf(notes.query(), form([where("kind", "=", "x")]), 0).analyze();
        expect(byForm.analysis.indexesUsed).toEqual(["kind"]);
        expect(JSON.parse(explainText(byForm))).toMatchObject({
            analysis: { indexUsed: true },
            results: [{ _id: "n3" }],
        });
        await notes.indexes().drop("kind");
        await notes.delete("n3");
        await notes.delete("n4");
    });

    test("a step the server can't read is the server's refusal", async () => {
        const steps = pipelineSteps('[{"type":"NOPE"}]');
        await expect(
            reader
                .project(PROJECT)
                .collection("orders")
                .query()
                .raw(...steps)
                .toDocuments(),
        ).rejects.toThrow(/400-/);
    });
});

describe("bulk changes", () => {
    test("update and delete matching change only the matching documents", async () => {
        const orders = it.client.project(PROJECT).collection("orders");
        const shipped = form([where("status", "=", "shipped")]);
        expect(await orders.updateWhere(requiredFilterOf(shipped, "Update Matching"), { archived: true })).toBe(2);
        expect((await orders.findById("o2"))?.archived).toBe(true);
        expect((await orders.findById("o1"))?.archived).toBeUndefined();
        const cancelled = form([where("status", "=", "cancelled")]);
        expect(await orders.deleteWhere(requiredFilterOf(cancelled, "Delete Matching"))).toBe(1);
        expect(await filtered(orders.query(), form([])).count()).toBe(6);
        expect(await orders.findById("o4")).toBeUndefined();
    });

    test("a reader can't change documents in bulk", async () => {
        const orders = reader.project(PROJECT).collection("orders");
        await expect(
            orders.deleteWhere(requiredFilterOf(form([where("status", "=", "open")]), "Delete Matching")),
        ).rejects.toBeInstanceOf(ForbiddenError);
    });
});
