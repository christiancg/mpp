import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { ItemStatus } from "../../src/core/classify.js";
import { bytesOf } from "../../src/core/codecs.js";
import { deletionsOf, indexesIn, syncedHash, withIndexDrops } from "../../src/core/indexes.js";
import { ItemKind } from "../../src/core/layout.js";
import { removeLocal, writeLocal } from "../../src/core/local.js";
import { pullPlan, pushPlan, type PushPlan } from "../../src/core/plans.js";
import { sha256, type MirrorState } from "../../src/core/state.js";
import { inspect, pull, push, type PushResult } from "../../src/core/sync.js";
import { FakeProject } from "./support/fake-project.js";

const PATH = "collections/orders/indexes.json";

let root: string;
let remote: FakeProject;
let gateway: ClientGateway;
let state: MirrorState;

async function edit(path: string, text: string): Promise<void> {
    await writeLocal(root, path, new TextEncoder().encode(text));
}

async function onSave(): Promise<PushResult> {
    const result = await push(root, state, gateway, pushPlan(await inspect(root, state, gateway)));
    state = result.state;
    return result;
}

async function planned(): Promise<PushPlan> {
    return withIndexDrops(root, pushPlan(await inspect(root, state, gateway), { allowDeletes: true }));
}

async function explicitPush(plan: PushPlan): Promise<PushResult> {
    const result = await push(root, state, gateway, plan);
    state = result.state;
    return result;
}

async function statusOf(path: string): Promise<string | undefined> {
    return (await inspect(root, state, gateway)).find((entry) => entry.path === path)?.status;
}

function indexCalls(): string[] {
    return remote.calls.filter((call) => call.includes("_INDEX"));
}

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-indexes-"));
    remote = new FakeProject();
    gateway = new ClientGateway(remote.asProject(), remote.asSharedModules());
    state = { connection: "local", project: "shop", items: {} };
    remote.collections.add("orders").add("customers");
    remote.indexes.set("orders", ["status"]);
    const result = await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)));
    state = result.state;
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("pull", () => {
    test("writes indexes.json only for a collection with indexes", () => {
        expect(readFileSync(join(root, PATH), "utf8")).toBe('[\n    "status"\n]\n');
        expect(Object.keys(state.items)).toEqual([PATH]);
    });
});

describe("push on save", () => {
    test("creates the missing indexes and never drops one", async () => {
        await edit(PATH, '["customerId"]');

        const result = await onSave();

        expect(result.outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        expect(indexCalls()).toEqual(["CREATE_INDEX orders customerId"]);
        expect(remote.indexes.get("orders")).toEqual(["status", "customerId"]);
        expect(await statusOf(PATH)).toBe(ItemStatus.LOCAL_MODIFIED);
        await onSave();
        expect(indexCalls()).toEqual(["CREATE_INDEX orders customerId"]);
    });

    test("a file that matches the server once created is in sync", async () => {
        await edit(PATH, '[\n  "status",\n  "customerId"\n]');

        await onSave();

        expect(await statusOf(PATH)).toBe(ItemStatus.UNCHANGED);
    });

    test("a new file for a collection without indexes creates them", async () => {
        await edit("collections/customers/indexes.json", '["email", "email"]');

        await onSave();

        expect(remote.indexes.get("customers")).toEqual(["email"]);
        expect(await statusOf("collections/customers/indexes.json")).toBe(ItemStatus.UNCHANGED);
    });

    test("an empty array creates nothing", async () => {
        await edit("collections/customers/indexes.json", "[]");

        const result = await onSave();

        expect(result.outcomes.map((outcome) => outcome.kind)).toEqual(["pushed"]);
        expect(indexCalls()).toEqual([]);
    });

    test("a server change between the read and the write is a conflict", async () => {
        await edit(PATH, '["status", "total"]');
        const plan = pushPlan(await inspect(root, state, gateway));
        remote.indexes.set("orders", ["status", "createdAt"]);

        const result = await explicitPush(plan);

        expect(result.outcomes.map((outcome) => outcome.kind)).toEqual(["conflict"]);
        expect(indexCalls()).toEqual([]);
    });

    test("an invalid file is refused before anything is sent", async () => {
        await edit(PATH, '{"fields":["status"]}');

        const result = await onSave();

        expect(result.outcomes).toMatchObject([
            {
                kind: "refused",
                message:
                    'must be a JSON array of field names or {"fieldName", "unique"} or {"fieldName", "text"} objects',
            },
        ]);
        expect(indexCalls()).toEqual([]);
    });
});

describe("MPP: Push", () => {
    test("lists each drop among the deletions and drops only once confirmed", async () => {
        await edit(PATH, '["customerId"]');
        await onSave();

        const plan = await planned();

        expect(plan.indexDrops).toEqual([{ path: PATH, collection: "orders", field: "status", text: false }]);
        expect(deletionsOf(plan)).toEqual(["drop index status on orders"]);
        await explicitPush(plan);
        expect(indexCalls()).toEqual(["CREATE_INDEX orders customerId", "DROP_INDEX orders status"]);
        expect(remote.indexes.get("orders")).toEqual(["customerId"]);
        expect(await statusOf(PATH)).toBe(ItemStatus.UNCHANGED);
    });

    test("keeping the indexes on the server drops nothing", async () => {
        await edit(PATH, "[]");

        const plan = await planned();
        await explicitPush({ ...plan, indexDrops: [] });

        expect(indexCalls()).toEqual([]);
        expect(await statusOf(PATH)).toBe(ItemStatus.LOCAL_MODIFIED);
    });

    test("deleting the file drops every listed index behind the same confirmation", async () => {
        remote.indexes.set("orders", ["status", "total"]);
        state = (await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)))).state;
        await removeLocal(root, PATH);

        const plan = await planned();

        expect(deletionsOf(plan)).toEqual(["drop index status on orders", "drop index total on orders"]);
        await explicitPush(plan);
        expect(remote.indexes.get("orders")).toEqual([]);
        expect(state.items[PATH]).toBeUndefined();
    });

    test("an invalid local file plans no drop and is refused by the write", async () => {
        await edit(PATH, "[1]");

        const plan = await planned();

        expect(plan.indexDrops).toEqual([]);
        expect((await explicitPush(plan)).outcomes.map((outcome) => outcome.kind)).toEqual(["refused"]);
    });

    test("any other deletion is listed by its path", () => {
        const entry = {
            path: "procedures/a.js",
            item: { kind: ItemKind.PROCEDURE, name: "a" },
            status: ItemStatus.LOCAL_DELETED,
            localHash: undefined,
            base: { version: 1, hash: "" },
            remote: { version: 1 },
        };
        const empty = { ...entry, path: PATH, item: { kind: ItemKind.INDEXES, name: "indexes", collection: "o" } };
        const plan = pushPlan([entry, empty], { allowDeletes: true });
        expect(deletionsOf(plan)).toEqual(["procedures/a.js", PATH]);
    });
});

describe("unique indexes", () => {
    const UNIQUE =
        '[\n    "status",\n    {\n        "fieldName": "tenantId,email",\n        "unique": true\n    }\n]\n';

    test("pull writes a unique index as an object", async () => {
        remote.indexes.set("customers", ["status", "tenantId,email"]);
        remote.uniqueIndexes.add("customers tenantId,email");

        state = (await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)))).state;

        expect(readFileSync(join(root, "collections/customers/indexes.json"), "utf8")).toBe(UNIQUE);
    });

    test("a save creates each unique index on its own and makes a plain one unique", async () => {
        await edit(PATH, '[{"fieldName":"status","unique":true},{"fieldName":"a,b","unique":true},"total"]');

        await onSave();

        expect(indexCalls()).toEqual([
            "CREATE_INDEX orders total",
            "CREATE_UNIQUE_INDEX orders a,b",
            "CREATE_UNIQUE_INDEX orders status",
        ]);
        expect(await statusOf(PATH)).toBe(ItemStatus.UNCHANGED);
    });

    test("making a unique index plain waits for a confirmed drop and then creates it again", async () => {
        remote.uniqueIndexes.add("orders status");
        state = (await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)))).state;
        await edit(PATH, '["status"]');

        await onSave();
        expect(indexCalls()).toEqual([]);
        const plan = await planned();
        expect(deletionsOf(plan)).toEqual(["drop index status on orders"]);
        await explicitPush(plan);

        expect(indexCalls()).toEqual(["DROP_INDEX orders status", "CREATE_INDEX orders status"]);
        expect(await statusOf(PATH)).toBe(ItemStatus.UNCHANGED);
    });

    test("an unknown key or a unique that is not a boolean is refused", async () => {
        for (const text of [
            '[{"fieldName":"a","uniqe":true}]',
            '[{"fieldName":"a","unique":"yes"}]',
            "[{}]",
            "[null]",
        ]) {
            await edit(PATH, text);
            expect((await onSave()).outcomes.map((outcome) => outcome.kind)).toEqual(["refused"]);
        }
    });

    test("one field listed both ways is unique", async () => {
        await edit(PATH, '["status", {"fieldName":"status","unique":true}]');

        await onSave();

        expect(indexCalls()).toEqual(["CREATE_UNIQUE_INDEX orders status"]);
    });
});

describe("text indexes", () => {
    const BOTH = '[\n    "title",\n    {\n        "fieldName": "title",\n        "text": true\n    }\n]\n';

    test("pull writes a text index as an object beside an ordinary one on the same field", async () => {
        remote.indexes.set("customers", ["title"]);
        remote.textIndexes.set("customers", ["title"]);

        state = (await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)))).state;

        expect(readFileSync(join(root, "collections/customers/indexes.json"), "utf8")).toBe(BOTH);
    });

    test("pull writes indexes.json for a collection that has only a text index", async () => {
        remote.textIndexes.set("customers", ["bio"]);

        state = (await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)))).state;

        expect(JSON.parse(readFileSync(join(root, "collections/customers/indexes.json"), "utf8"))).toEqual([
            { fieldName: "bio", text: true },
        ]);
    });

    test("a save creates a text index even when an ordinary one holds the field", async () => {
        await edit(PATH, '["status", {"fieldName":"status","text":true}, {"fieldName":"title","text":true}]');

        await onSave();

        expect(indexCalls()).toEqual(["CREATE_TEXT_INDEX orders status", "CREATE_TEXT_INDEX orders title"]);
        expect(remote.indexes.get("orders")).toEqual(["status"]);
        expect(await statusOf(PATH)).toBe(ItemStatus.UNCHANGED);
    });

    test("an ordinary index does not stand in for a text one, nor a text one for an ordinary one", async () => {
        remote.textIndexes.set("orders", ["title"]);
        state = (await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)))).state;
        await edit(PATH, '["status", "title"]');

        await onSave();
        expect(indexCalls()).toEqual(["CREATE_INDEX orders title"]);
        expect(await statusOf(PATH)).toBe(ItemStatus.LOCAL_MODIFIED);

        const plan = await planned();
        expect(plan.indexDrops).toEqual([{ path: PATH, collection: "orders", field: "title", text: true }]);
        expect(deletionsOf(plan)).toEqual(["drop text index title on orders"]);
        await explicitPush(plan);

        expect(indexCalls()).toEqual(["CREATE_INDEX orders title", "DROP_TEXT_INDEX orders title"]);
        expect(remote.indexes.get("orders")).toEqual(["status", "title"]);
        expect(remote.textIndexes.get("orders")).toEqual([]);
        expect(await statusOf(PATH)).toBe(ItemStatus.UNCHANGED);
    });

    test("a remote text index added after the pull shows the file as changed on the server", async () => {
        remote.textIndexes.set("orders", ["title"]);

        expect(await statusOf(PATH)).toBe(ItemStatus.REMOTE_MODIFIED);
    });

    test("deleting the file drops the text index with its own operation", async () => {
        remote.textIndexes.set("orders", ["title"]);
        state = (await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)))).state;
        await removeLocal(root, PATH);

        const plan = await planned();

        expect(deletionsOf(plan)).toEqual(["drop index status on orders", "drop text index title on orders"]);
        await explicitPush(plan);
        expect(indexCalls()).toEqual(["DROP_INDEX orders status", "DROP_TEXT_INDEX orders title"]);
        expect(state.items[PATH]).toBeUndefined();
    });

    test("a text index that is also unique, or a text flag that is not a boolean, is refused", async () => {
        const refusals = [
            ['[{"fieldName":"a","unique":true,"text":true}]', "a text index cannot be unique"],
            ['[{"fieldName":"a","text":1}]', "must be a JSON array of field names"],
        ] as const;
        for (const [text, message] of refusals) {
            await edit(PATH, text);
            const { outcomes } = await onSave();
            expect(outcomes.map((outcome) => outcome.kind)).toEqual(["refused"]);
            const [outcome] = outcomes;
            expect(outcome !== undefined && "message" in outcome ? outcome.message : "").toMatch(
                new RegExp(`^${message}`),
            );
        }
        expect(indexCalls()).toEqual([]);
    });
});

describe("helpers", () => {
    test("stats of other projects, the run history and malformed rows are ignored", () => {
        expect(
            indexesIn(
                {
                    projects: [
                        { name: "other", collections: [{ name: "orders", indexes: ["x"] }] },
                        {
                            name: "shop",
                            collections: [
                                { name: "orders", indexes: ["b", "a", "b", 3], uniqueIndexes: ["b"] },
                                { name: "posts", indexes: [], textIndexes: ["body", 1] },
                                { name: "script_runs", indexes: ["startedAt"] },
                                { name: 5, indexes: ["x"] },
                                "junk",
                                { name: "empty", indexes: [] },
                                { name: "noList" },
                            ],
                        },
                    ],
                },
                "shop",
            ),
        ).toEqual(
            new Map([
                [
                    "orders",
                    [
                        { fieldName: "a", unique: false, text: false },
                        { fieldName: "b", unique: true, text: false },
                    ],
                ],
                ["posts", [{ fieldName: "body", unique: false, text: true }]],
            ]),
        );
        expect(indexesIn({}, "shop")).toEqual(new Map());
    });

    test("only an index file the server does not match keeps a different base hash", () => {
        const content = bytesOf("return 1;");
        expect(syncedHash({ kind: ItemKind.PROCEDURE, name: "a" }, content, 3)).toBe(sha256(content));
        const item = { kind: ItemKind.INDEXES, name: "indexes", collection: "orders" };
        expect(syncedHash(item, bytesOf("[]"), "")).toBe(sha256(bytesOf("[]")));
        expect(syncedHash(item, bytesOf("[]"), "sha:other")).toBe("sha:other");
    });
});
