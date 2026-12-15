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
    return indexesIn(await it.client.project(PROJECT).stats(), PROJECT).get("orders");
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
        expect(indexesIn(await it.client.project(PROJECT).stats(), PROJECT).get("customers")).toEqual(["email"]);
    });
});
