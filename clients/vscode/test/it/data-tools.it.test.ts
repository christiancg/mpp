import { existsSync } from "node:fs";
import { join } from "node:path";
import type { Document } from "mpp-client";
import { afterEach, beforeAll, describe, expect, test } from "vitest";
import type { BrowseForm } from "../../src/core/browser-messages.js";
import { ItemStatus } from "../../src/core/classify.js";
import { movedPaths } from "../../src/core/creation.js";
import {
    batchesOf,
    documentsIn,
    EXPORT_PAGE,
    exportEnd,
    exportLines,
    exportStart,
    formatOf,
    IMPORT_BATCH,
} from "../../src/core/data-transfer.js";
import { pageOf, queryOf } from "../../src/core/document-query.js";
import { nodeStatsLines, projectStatsLines } from "../../src/core/stats.js";
import { inspect } from "../../src/core/sync.js";
import { MirrorHarness, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "data_tools";
const COUNT = 1_200;
let mirror: MirrorHarness | undefined;

const ALL: BrowseForm = { conditions: [], match: "all", sort: { field: "_id", order: "ASC" }, pageSize: EXPORT_PAGE };

function jsonLines(count: number, from = 0): string {
    return Array.from({ length: count }, (_, index) => {
        const n = from + index;
        return JSON.stringify({ _id: `d${String(n).padStart(5, "0")}`, n, odd: n % 2 === 1 });
    }).join("\n");
}

async function importText(
    collection: string,
    text: string,
    name: string,
): Promise<{ inserted: number; updated: number }> {
    const totals = { inserted: 0, updated: 0 };
    for (const batch of batchesOf(documentsIn(text, name), IMPORT_BATCH)) {
        const saved = await it.client.project(PROJECT).collection(collection).bulkSave(batch);
        totals.inserted += saved.insertedIds.length;
        totals.updated += saved.updatedIds.length;
    }
    return totals;
}

async function exportText(collection: string, name: string, form: BrowseForm = ALL): Promise<string> {
    const format = formatOf(name);
    let text = exportStart(format);
    let written = 0;
    for (let more = true; more;) {
        const rows: Document[] = await queryOf(
            it.client.project(PROJECT).collection(collection).query(),
            form,
            written,
        ).toDocuments();
        const page = pageOf(rows, EXPORT_PAGE);
        text += exportLines(page.rows, format, written === 0);
        written += page.rows.length;
        more = page.hasMore;
    }
    return text + exportEnd(format, written === 0);
}

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.collection("items").create();
    await project.collection("empty").create();
    await project.collection("people").create();
    await project.collection("people").bulkSave([
        { _id: "p1", email: "a@x.io" },
        { _id: "p2", email: "a@x.io" },
    ]);
});

afterEach(() => {
    mirror?.dispose();
    mirror = undefined;
});

describe("import and export", () => {
    test("1 200 JSON Lines documents go in three batches, come back out equal, and a re-import updates them", async () => {
        expect(await importText("items", jsonLines(COUNT), "items.jsonl")).toEqual({ inserted: COUNT, updated: 0 });
        const exported = await exportText("items", "items.jsonl");
        expect(exported.trimEnd().split("\n")).toHaveLength(COUNT);
        expect(documentsIn(exported, "items.jsonl")).toEqual(documentsIn(jsonLines(COUNT), "items.jsonl"));
        expect(await importText("items", exported, "items.jsonl")).toEqual({ inserted: 0, updated: COUNT });
        const asArray = await exportText("items", "items.json");
        expect(documentsIn(asArray, "items.json")).toHaveLength(COUNT);
    });

    test("an export of the browser's filter holds only the matching documents", async () => {
        const odd: BrowseForm = { ...ALL, conditions: [{ field: "odd", operator: "=", value: "true" }] };
        const rows = documentsIn(await exportText("items", "odd.jsonl", odd), "odd.jsonl");
        expect(rows).toHaveLength(COUNT / 2);
        expect(rows.every((row) => row.odd === true)).toBe(true);
    });

    test("an empty collection exports an empty array", async () => {
        expect(JSON.parse(await exportText("empty", "empty.json"))).toEqual([]);
    });

    test("a batch the server refuses stops the import, and the earlier batches stay", async () => {
        const people = it.client.project(PROJECT).collection("people");
        await people.delete("p2");
        await people.indexes().createUnique("email");
        const batches = batchesOf(documentsIn(`${jsonLines(2)}\n{"_id": "p3", "email": "a@x.io"}`, "x.jsonl"), 2);
        await people.bulkSave(batches[0] ?? []);
        await expect(people.bulkSave(batches[1] ?? [])).rejects.toThrow(/409-26/);
        expect(await people.findById("d00001")).toBeDefined();
        expect(await people.findById("p3")).toBeUndefined();
    });
});

describe("indexes made from the tree", () => {
    test("a unique index over duplicates is refused with 409-26 and nothing changes", async () => {
        const project = it.client.project(PROJECT);
        await project.collection("people").save({ _id: "p9", nick: "same" });
        await project.collection("people").save({ _id: "p8", nick: "same" });
        await expect(project.collection("people").indexes().createUnique("nick")).rejects.toThrow(/409-26/);
    });

    test("after a create on the server the pulled indexes.json is in step, so a push changes nothing", async () => {
        const project = it.client.project(PROJECT);
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        await project.collection("items").indexes().createCompound("odd", "n");
        await mirror.pull(new Set(["collections/items/indexes.json"]));
        expect(JSON.parse(mirror.read("collections/items/indexes.json"))).toContain("odd,n");
        const entries = await inspect(mirror.root, mirror.state, mirror.gateway);
        expect(entries.filter((entry) => entry.status !== ItemStatus.UNCHANGED).map((entry) => entry.path)).toEqual([]);
        expect((await mirror.push()).outcomes).toEqual([]);
    });
});

describe("moving project files", () => {
    test("a moved file and a moved folder leave the mirror with only the new paths", async () => {
        const files = it.client.project(PROJECT).files();
        await files.write("/a.txt", "a");
        await files.write("/img/one.png", "1");
        await files.write("/img/sub/two.png", "2");
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();

        await files.move("/a.txt", "/docs/a.txt", { createParents: true });
        await mirror.pull(movedPaths(Object.keys(mirror.state.items), "/a.txt", "/docs/a.txt"));
        await files.move("/img", "/assets", { createParents: true });
        await mirror.pull(movedPaths(Object.keys(mirror.state.items), "/img", "/assets"));

        expect(existsSync(join(mirror.root, "files/a.txt"))).toBe(false);
        expect(mirror.read("files/docs/a.txt")).toBe("a");
        expect(existsSync(join(mirror.root, "files/img/one.png"))).toBe(false);
        expect(mirror.read("files/assets/one.png")).toBe("1");
        expect(mirror.read("files/assets/sub/two.png")).toBe("2");
        const entries = await inspect(mirror.root, mirror.state, mirror.gateway);
        expect(entries.filter((entry) => entry.status !== ItemStatus.UNCHANGED)).toEqual([]);
    });

    test("moving onto an existing file is 409-20 until overwrite is asked", async () => {
        const files = it.client.project(PROJECT).files();
        await files.write("/x.txt", "x");
        await files.write("/y.txt", "y");
        await expect(files.move("/x.txt", "/y.txt")).rejects.toThrow(/409-20/);
        await files.move("/x.txt", "/y.txt", { overwrite: true });
        expect(await files.readText("/y.txt")).toBe("x");
    });

    test("moving a folder into itself is the server's 400-51", async () => {
        await expect(it.client.project(PROJECT).files().move("/assets", "/assets/inner")).rejects.toThrow(/400-51/);
    });

    test("the server's stats read as one line per collection, and an admin gets the node-wide lines", async () => {
        const project = it.client.project(PROJECT);
        const stats = project.collection("stats");
        await stats.create();
        await stats.indexes().create("kind");
        await stats.indexes().createUnique("code");
        await stats.bulkSave([
            { _id: "s1", kind: "a", code: "x" },
            { _id: "s2", kind: "b", code: "y" },
        ]);
        const lines = projectStatsLines(await project.stats(), PROJECT) ?? [];
        expect(lines[0]).toMatch(/^\d+ collections, \d+ indexes, \d+ pages?, [\d,]+ documents, [\d.]+ (B|KiB|MiB)$/);
        expect(lines).toContainEqual(expect.stringMatching(/^Files: \d+ entr(y|ies), /));
        expect(lines).toContainEqual(
            expect.stringMatching(/^stats: 2 documents, 1 page, [\d.]+ (B|KB), indexes kind, code \(unique\)$/),
        );
        expect(projectStatsLines(await project.stats(), "no_such_project")).toBeUndefined();
        const node = nodeStatsLines(await it.client.projectStats());
        expect(node.map((line) => line.split(":")[0])).toEqual([
            "Totals",
            "Memory",
            "Triggers",
            "Schedules",
            "Scripts",
            "Live streams",
            "Background",
            "In-doubt transactions",
        ]);
    });
});
