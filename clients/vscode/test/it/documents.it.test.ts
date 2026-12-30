import { GeoPoint, Order } from "mpp-client";
import { afterEach, beforeAll, describe, expect, test } from "vitest";
import { ACTIVITY_LIMIT, RUN_STARTED_FIELD, runRowOf, type RunRow } from "../../src/core/activity.js";
import { SCRIPT_RUNS_COLLECTION } from "../../src/core/catalogue.js";
import { encodeDocument } from "../../src/core/codecs.js";
import { contentVersion } from "../../src/core/gateway.js";
import { removeLocal } from "../../src/core/local.js";
import { queryFile } from "../../src/core/query.js";
import { sha256 } from "../../src/core/state.js";
import { eventually, MirrorHarness, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "docs_shop";
let mirror: MirrorHarness;

async function track(id: string): Promise<void> {
    const found = await it.client.project(PROJECT).collection("orders").findById(id);
    const content = new TextEncoder().encode(encodeDocument(found ?? {}));
    const path = `data/orders/${id}.json`;
    await mirror.write(path, content);
    mirror.state = {
        ...mirror.state,
        items: { ...mirror.state.items, [path]: { version: contentVersion(content), hash: sha256(content) } },
    };
}

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.collection("orders").create();
    await project.collection("orders").bulkSave([
        { _id: "o1", total: 3, at: GeoPoint.of(1, 2) },
        { _id: "o2", total: 5 },
    ]);
});

afterEach(() => {
    mirror.dispose();
});

describe("documents in a mirror", () => {
    test("an edited document is saved, custom values included", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await track("o1");
        expect(mirror.read("data/orders/o1.json")).toContain('"#geo(1,2)"');
        await mirror.write("data/orders/o1.json", JSON.stringify({ _id: "o1", total: 4, at: "#geo(3,4)" }));
        expect((await mirror.push()).outcomes[0]).toMatchObject({ path: "data/orders/o1.json", kind: "pushed" });
        expect(await it.client.project(PROJECT).collection("orders").findById("o1")).toEqual({
            _id: "o1",
            total: 4,
            at: GeoPoint.of(3, 4),
        });
    });

    test("a change made on the server meanwhile is a conflict and nothing is overwritten", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await track("o2");
        await it.client.project(PROJECT).collection("orders").save({ _id: "o2", total: 99 });
        await mirror.write("data/orders/o2.json", JSON.stringify({ total: 6 }));
        expect((await mirror.push()).conflicts).toEqual(["data/orders/o2.json"]);
        expect((await it.client.project(PROJECT).collection("orders").findById("o2"))?.total).toBe(99);
    });

    test("a new file inserts, and a removed one is deleted only when allowed", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.write("data/orders/o9.json", JSON.stringify({ total: 9 }));
        expect((await mirror.push()).outcomes[0]).toMatchObject({ kind: "pushed" });
        expect(await it.client.project(PROJECT).collection("orders").findById("o9")).toEqual({ _id: "o9", total: 9 });
        await removeLocal(mirror.root, "data/orders/o9.json");
        expect((await mirror.push()).outcomes).toEqual([]);
        expect((await mirror.push(true)).outcomes).toEqual([{ path: "data/orders/o9.json", kind: "deleted" }]);
        expect(await it.client.project(PROJECT).collection("orders").findById("o9")).toBeUndefined();
    });

    test("a document of a collection the project does not have yet is pushed, and creates the collection", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.write("data/invoices/i1.json", JSON.stringify({ total: 7 }));
        expect((await mirror.pull()).pulled).not.toContain("data/invoices/i1.json");
        expect((await mirror.push()).outcomes).toEqual([
            expect.objectContaining({ path: "data/invoices/i1.json", kind: "pushed" }),
        ]);
        expect(await it.client.project(PROJECT).collection("invoices").findById("i1")).toEqual({ _id: "i1", total: 7 });
    });

    test("an insert of an id that already exists is a conflict", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.write("data/orders/o2.json", JSON.stringify({ total: 1 }));
        expect((await mirror.push()).conflicts).toEqual(["data/orders/o2.json"]);
    });

    test("a query file runs as an aggregate", async () => {
        const file = queryFile(
            JSON.stringify({
                collection: "orders",
                pipeline: [{ type: "FILTER", operator: { fieldOperatorType: "EQUALS", field: "_id", value: "o2" } }],
            }),
        );
        const rows = await it.client
            .project(PROJECT)
            .collection(file.collection)
            .query()
            .raw(...file.pipeline)
            .toDocuments();
        expect(rows).toEqual([{ _id: "o2", total: 99 }]);
    });
});

describe("the activity of a project", () => {
    test("a procedure call shows up in the listened run history", async () => {
        const project = it.client.project(PROJECT);
        await project.procedures().save({ name: "ping", source: 'console.log("pong");\nreturn 1;' });
        await project.procedures().call("ping");
        const runs = await eventually(
            async () => (await project.listCollections()).includes(SCRIPT_RUNS_COLLECTION),
            (present) => present,
        );
        expect(runs).toBe(true);
        let rows: readonly RunRow[] = [];
        const history = project.collection(SCRIPT_RUNS_COLLECTION);
        const subscription = await history.listen(
            history.query().sort(RUN_STARTED_FIELD, Order.DESC).limit(ACTIVITY_LIMIT),
            {
                onUpdate: (update) => {
                    rows = update.results.map(runRowOf);
                },
            },
        );
        try {
            await project.procedures().call("ping");
            const seen = await eventually(
                () => Promise.resolve(rows.filter((row) => row.name === "ping").length),
                (count) => count >= 2,
            );
            expect(seen).toBeGreaterThanOrEqual(2);
            expect(rows[0]).toMatchObject({ kind: "CALL_PROCEDURE", name: "ping" });
            expect(rows[0]?.startedAt).toBeGreaterThan(0);
        } finally {
            await subscription.close();
        }
    });
});
