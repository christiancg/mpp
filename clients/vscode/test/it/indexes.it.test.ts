import { afterEach, beforeAll, describe, expect, test } from "vitest";
import { ItemStatus } from "../../src/core/classify.js";
import { deletionsOf, indexesIn, withIndexDrops } from "../../src/core/indexes.js";
import { pushPlan } from "../../src/core/plans.js";
import { inspect, push } from "../../src/core/sync.js";
import { MirrorHarness, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "mirror_indexes";
const PATH = "collections/orders/indexes.json";
let mirror: MirrorHarness;

async function serverIndexes(): Promise<string[] | undefined> {
    return indexesIn(await it.client.project(PROJECT).stats(), PROJECT)
        .get("orders")
        ?.map((index) => index.fieldName);
}

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.collection("orders").create();
    await project.collection("customers").create();
    await project.collection("orders").indexes().create("status", "customerId");
});

afterEach(() => {
    mirror.dispose();
});

describe("indexes in a mirror of a real project", () => {
    test("pull writes indexes.json for the collection that has indexes, and only for it", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        expect(JSON.parse(mirror.read(PATH))).toEqual(["customerId", "status"]);
        expect(Object.keys(mirror.state.items)).not.toContain("collections/customers/indexes.json");
    });

    test("a save creates the new index, and only MPP: Push drops a removed one, after listing it", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        await mirror.write(PATH, '["createdAt", "customerId", "status"]');
        await mirror.push();
        expect(await serverIndexes()).toEqual(["createdAt", "customerId", "status"]);

        await mirror.write(PATH, '["createdAt", "customerId"]');
        await mirror.push();
        expect(await serverIndexes()).toEqual(["createdAt", "customerId", "status"]);
        const entries = await inspect(mirror.root, mirror.state, mirror.gateway);
        expect(entries.find((entry) => entry.path === PATH)?.status).toBe(ItemStatus.LOCAL_MODIFIED);

        const plan = await withIndexDrops(mirror.root, pushPlan(entries, { allowDeletes: true }));
        expect(deletionsOf(plan)).toEqual(["drop index status on orders"]);
        const result = await push(mirror.root, mirror.state, mirror.gateway, plan);
        mirror.state = result.state;
        expect(result.outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        expect(await serverIndexes()).toEqual(["createdAt", "customerId"]);
        const after = await inspect(mirror.root, mirror.state, mirror.gateway);
        expect(after.every((entry) => entry.status === ItemStatus.UNCHANGED)).toBe(true);
    });

    test("a new file for a collection without indexes creates them on save", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        await mirror.write("collections/customers/indexes.json", '["email"]');
        const result = await mirror.push();
        expect(result.outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        expect(indexesIn(await it.client.project(PROJECT).stats(), PROJECT).get("customers")).toEqual([
            { fieldName: "email", unique: false, text: false },
        ]);
    });

    test("a unique compound index travels both ways and the server enforces it", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        const path = "collections/members/indexes.json";
        await it.client.project(PROJECT).collection("members").create();
        await mirror.write(path, '[{"fieldName":"tenantId,email","unique":true}]');
        expect((await mirror.push()).outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        const members = it.client.project(PROJECT).collection("members");
        await members.save({ _id: "m1", tenantId: "t1", email: "ana@x" });
        await expect(members.save({ _id: "m2", tenantId: "t1", email: "ANA@x" })).rejects.toMatchObject({
            rawCode: "409-26",
        });
        const fresh = new MirrorHarness(it.client, PROJECT);
        await fresh.pull();
        expect(JSON.parse(fresh.read(path))).toEqual([{ fieldName: "tenantId,email", unique: true }]);
        fresh.dispose();
    });

    test("a text index beside an ordinary one on the same field travels both ways and is dropped on its own", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        const path = "collections/articles/indexes.json";
        const project = it.client.project(PROJECT);
        await project.collection("articles").create();
        await mirror.write(path, '["title", {"fieldName":"title","text":true}]');
        expect((await mirror.push()).outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        expect(indexesIn(await project.stats(), PROJECT).get("articles")).toEqual([
            { fieldName: "title", unique: false, text: false },
            { fieldName: "title", unique: false, text: true },
        ]);
        const fresh = new MirrorHarness(it.client, PROJECT);
        await fresh.pull();
        expect(JSON.parse(fresh.read(path))).toEqual(["title", { fieldName: "title", text: true }]);
        fresh.dispose();

        await mirror.write(path, '["title"]');
        const plan = await withIndexDrops(
            mirror.root,
            pushPlan(await inspect(mirror.root, mirror.state, mirror.gateway), { allowDeletes: true }),
        );
        expect(deletionsOf(plan)).toEqual(["drop text index title on articles"]);
        const result = await push(mirror.root, mirror.state, mirror.gateway, plan);
        mirror.state = result.state;
        expect(result.outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        expect(indexesIn(await project.stats(), PROJECT).get("articles")).toEqual([
            { fieldName: "title", unique: false, text: false },
        ]);
    });

    test("a duplicate value is refused with the server's reason, never reported as a conflict", async () => {
        const accounts = it.client.project(PROJECT).collection("accounts");
        await accounts.create();
        await accounts.save({ _id: "a1", phone: "111", email: "ana@x" });
        await accounts.save({ _id: "a2", phone: "111" });
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        const path = "collections/accounts/indexes.json";

        await mirror.write(path, '[{"fieldName":"phone","unique":true}]');
        expect((await mirror.push()).outcomes).toMatchObject([
            { path, kind: "refused", code: "409-26", message: expect.stringContaining("a1 and a2") as string },
        ]);

        await mirror.write(path, '[{"fieldName":"email","unique":true}]');
        expect((await mirror.push()).outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        await mirror.write("data/accounts/a3.json", '{"_id":"a3","email":"ANA@x"}');
        expect((await mirror.push()).outcomes).toMatchObject([
            { path: "data/accounts/a3.json", kind: "refused", code: "409-26" },
        ]);
    });
});
