import { strict as assert } from "node:assert";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { Collection, Document, Stored } from "mpp-client";
import * as vscode from "vscode";
import type { TreeNode } from "../../src/vscode/server-tree.js";
import { until } from "./support/dap.js";
import { withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const PROJECT = "gaps_vs";
const BARE = "gaps_vs_bare";
const world = new DebugWorld({ connection: "gaps_vs", projects: [PROJECT], sources: [], collections: ["orders"] });
const scratch = mkdtempSync(join(tmpdir(), "mpp-gaps-"));

type Dialog = "showOpenDialog" | "showSaveDialog";

function node(type: string, extra: object = {}, project = PROJECT): object {
    return { type, connection: world.options.connection, project, collection: "orders", ...extra };
}

function inMirror(path: string): string {
    return join(world.rootOf(PROJECT), ...path.split("/"));
}

function orders(): Collection<Document, Stored<Document>> {
    return world.client.project(PROJECT).collection("orders");
}

async function run(command: string, argument: unknown, answers: unknown[]): ReturnType<typeof withAnswers> {
    return withAnswers(answers, () => vscode.commands.executeCommand(command, argument));
}

async function withDialog(dialog: Dialog, result: unknown, body: () => Promise<void>): Promise<void> {
    const window = vscode.window as unknown as Record<Dialog, () => Thenable<unknown>>;
    const saved = window[dialog];
    window[dialog] = () => Promise.resolve(result);
    try {
        await body();
    } finally {
        window[dialog] = saved;
    }
}

async function openQueryFile(name: string, query: object): Promise<void> {
    const path = inMirror(`queries/${name}.json`);
    mkdirSync(inMirror("queries"), { recursive: true });
    writeFileSync(path, JSON.stringify(query));
    await vscode.window.showTextDocument(vscode.Uri.file(path));
}

async function indexNames(): Promise<string[]> {
    const children = await world.api.tree.getChildren(node("indexes") as TreeNode);
    return children.map((child) => (child.type === "index" ? child.index.field : child.type));
}

suite("Documents, indexes, files and server info from the tree", () => {
    suiteSetup(async () => {
        await world.setUp();
        await world.client.project(BARE).create();
        await world.client.project(BARE).collection("orders").create();
        await orders().bulkSave([
            { _id: "o1", status: "open", total: 5 },
            { _id: "o2", status: "shipped", total: 12 },
            { _id: "o3", status: "shipped", total: 7 },
        ]);
    });

    suiteTeardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        rmSync(scratch, { recursive: true, force: true });
        await world.client.project(BARE).drop();
        await world.tearDown();
    });

    teardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
    });

    test("New Document on Documents writes data/<collection>/<id>.json, and a push saves it", async () => {
        const seen = await run("mpp.newDocument", node("documents"), ["n1"]);
        assert.deepEqual(seen.errors, []);
        const path = inMirror("data/orders/n1.json");
        assert.deepEqual(JSON.parse(readFileSync(path, "utf8")), { _id: "n1" });
        assert.equal(vscode.window.activeTextEditor?.document.uri.fsPath, path);
        await vscode.commands.executeCommand("mpp.push", vscode.Uri.file(world.rootOf(PROJECT)));
        await until(
            () => orders().findById("n1"),
            (found) => found !== undefined,
            "the pushed document",
        );
    });

    test("New Document with an id the server holds opens that document instead", async () => {
        const seen = await run("mpp.newDocument", node("documents"), ["o2"]);
        assert.match(seen.errors.join(), /o2 already exists in orders, so it was opened instead/);
        assert.deepEqual(JSON.parse(readFileSync(inMirror("data/orders/o2.json"), "utf8")), {
            _id: "o2",
            status: "shipped",
            total: 12,
        });
    });

    test("New Document on a project without a mirror offers the pull first, and declining stops", async () => {
        const seen = await run("mpp.newDocument", node("documents", {}, BARE), [undefined]);
        assert.match(seen.warnings.join(), /gaps_vs_bare has no mirror/);
        assert.equal(seen.inputs.length, 0);
    });

    test("New Index of every kind lists under Indexes, and the mirror's indexes.json follows", async () => {
        const kinds = [
            [{ label: "Index", indexKind: "index" }, "status"],
            [{ label: "Compound index", indexKind: "compound" }, "status, total"],
            [{ label: "Unique index", indexKind: "unique" }, "code"],
            [{ label: "Text index", indexKind: "text" }, "note"],
        ] as const;
        for (const [kind, fields] of kinds) {
            const seen = await run("mpp.newIndex", node("indexes"), [kind, fields]);
            assert.deepEqual(seen.errors, [], `${kind.label}: ${seen.errors.join()}`);
        }
        assert.deepEqual((await indexNames()).sort(), ["code", "note", "status", "status,total"]);
        const pulled = JSON.parse(readFileSync(inMirror("collections/orders/indexes.json"), "utf8")) as unknown[];
        assert.equal(pulled.length, 4);
    });

    test("New Index refuses a unique index over duplicates with the server's 409-26", async () => {
        const seen = await run("mpp.newIndex", node("indexes"), [
            { label: "Unique index", indexKind: "unique" },
            "status",
        ]);
        assert.match(seen.errors.join(), /409-26/);
        const status = (await world.api.tree.getChildren(node("indexes") as TreeNode)).find(
            (child) => child.type === "index" && child.index.field === "status",
        );
        assert.equal(status?.type === "index" && status.index.unique, false);
    });

    test("Drop Index asks first: Cancel keeps it, Drop removes it", async () => {
        const [index] = (await world.api.tree.getChildren(node("indexes") as TreeNode)).filter(
            (child) => child.type === "index" && child.index.field === "code",
        );
        assert.ok(index);
        const kept = await run("mpp.dropIndex", index, [undefined]);
        assert.match(kept.warnings.join(), /Drop the unique index code on orders\?/);
        assert.ok((await indexNames()).includes("code"));
        await run("mpp.dropIndex", index, ["Drop"]);
        assert.ok(!(await indexNames()).includes("code"));
    });

    test("Import Documents asks first, sends nothing on Cancel, then saves every line", async () => {
        const file = join(scratch, "more.ndjson");
        writeFileSync(file, '{"_id": "i1", "total": 1}\n\n{"_id": "o1", "total": 99}\n');
        await withDialog("showOpenDialog", [vscode.Uri.file(file)], async () => {
            const cancelled = await run("mpp.importDocuments", node("documents"), [undefined]);
            assert.match(cancelled.warnings.join(), /Import 2 documents into orders\?/);
            assert.equal(await orders().findById("i1"), undefined);
            const seen = await run("mpp.importDocuments", node("documents"), ["Import"]);
            assert.deepEqual(seen.errors, []);
        });
        assert.equal((await orders().findById("i1"))?.total, 1);
        assert.equal((await orders().findById("o1"))?.total, 99);
    });

    test("Import Documents with a bad line names it and sends nothing", async () => {
        const file = join(scratch, "bad.ndjson");
        writeFileSync(file, '{"_id": "b1"}\nnot json\n');
        await withDialog("showOpenDialog", [vscode.Uri.file(file)], async () => {
            const seen = await run("mpp.importDocuments", node("documents"), []);
            assert.match(seen.errors.join(), /line 2 is not JSON/);
        });
        assert.equal(await orders().findById("b1"), undefined);
    });

    test("Export Documents of the browser's filter writes only the matching rows", async () => {
        const file = join(scratch, "shipped.ndjson");
        const shipped = {
            conditions: [{ field: "status", operator: "=", value: "shipped" }],
            match: "all",
            sort: undefined,
            limit: 50,
        };
        await withDialog("showSaveDialog", vscode.Uri.file(file), async () => {
            await world.api.documents.handle(
                { connection: world.options.connection, project: PROJECT, collection: "orders" },
                { kind: "export", ...shipped },
            );
        });
        const ids = readFileSync(file, "utf8")
            .trim()
            .split("\n")
            .map((line) => (JSON.parse(line) as { _id: string })._id);
        assert.deepEqual(ids, ["o2", "o3"]);
    });

    test(
        "Rename or Move renames a file, asks before replacing, and moves a directory; the mirror follows",
        renameOrMove,
    );

    test("a connection shows its server's version and details, and Show Server Info prints them", async () => {
        const connection = { type: "connection", connection: world.options.connection } as const;
        await world.api.tree.getChildren(connection);
        const item = world.api.tree.getTreeItem(connection);
        assert.match(String(item.description), /\S/);
        const resolved = await world.api.tree.resolveTreeItem(item, connection);
        const tooltip = resolved.tooltip instanceof vscode.MarkdownString ? resolved.tooltip.value : "";
        assert.match(tooltip, /State: READY/);
        assert.match(tooltip, /Protocol: \d+/);
        assert.match(tooltip, /Cluster: off/);
        const seen = await run("mpp.showServerInfo", connection, []);
        assert.deepEqual(seen.errors, []);
        const picked = await run("mpp.showServerInfo", undefined, [world.options.connection]);
        assert.deepEqual(picked.errors, []);
    });

    test("Show Project Stats works from a project and from the palette, and names a project it can't find", async () => {
        const seen = await run("mpp.showProjectStats", node("project"), []);
        assert.deepEqual(seen.errors, []);
        const picked = await run("mpp.showProjectStats", undefined, [world.options.connection, PROJECT]);
        assert.deepEqual(picked.errors, []);
        const cancelled = await run("mpp.showProjectStats", undefined, [undefined]);
        assert.deepEqual(cancelled.errors, []);
        const missing = await run("mpp.showProjectStats", node("project", {}, "gaps_vs_missing"), []);
        assert.match(missing.errors.join(), /gaps_vs_missing is not a project you can see on gaps_vs/);
    });

    test("Explain Query on a query file opens the analysis next to it", async () => {
        await openQueryFile("shipped", {
            collection: "orders",
            pipeline: [{ type: "FILTER", operator: { fieldOperatorType: "EQUALS", field: "status", value: "open" } }],
        });
        await vscode.commands.executeCommand("mpp.explainQuery");
        const opened = await until(
            () =>
                vscode.window.visibleTextEditors.find((editor) =>
                    editor.document.uri.path.endsWith("orders.explain.json"),
                ),
            (editor) => editor !== undefined,
            "the explain output",
        );
        const shown = JSON.parse(opened?.document.getText() ?? "{}") as { analysis: { indexUsed: boolean } };
        assert.equal(shown.analysis.indexUsed, true);
    });

    test("a query file with an unknown key is refused by Run as Query and Explain Query", async () => {
        for (const command of ["mpp.runQuery", "mpp.explainQuery"]) {
            await openQueryFile("misspelled", { collection: "orders", steps: [] });
            const seen = await run(command, undefined, []);
            assert.match(seen.errors.join(), /unknown "steps"/);
        }
    });
});

function firstSelection(seen: Awaited<ReturnType<typeof withAnswers>>): string {
    const [box] = seen.inputs;
    const [start = 0, end = 0] = box?.valueSelection ?? [];
    return box?.value?.slice(start, end) ?? "";
}

async function renameOrMove(): Promise<void> {
    const files = world.client.project(PROJECT).files();
    await files.write("/a.txt", "a");
    await files.write("/b.txt", "b");
    await files.write("/img/one.png", "1");
    await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(world.rootOf(PROJECT)));
    const file = {
        type: "item",
        connection: world.options.connection,
        project: PROJECT,
        item: { kind: "file", name: "/a.txt" },
    };
    const asked = await run("mpp.moveFile", file, ["/b.txt", undefined]);
    assert.match(asked.warnings.join(), /\/b.txt already exists on gaps_vs\. Replace it\?/);
    assert.equal(await files.readText("/a.txt"), "a");
    await run("mpp.moveFile", file, ["/docs/a.txt"]);
    assert.equal(await files.readText("/docs/a.txt"), "a");
    assert.ok(!existsSync(inMirror("files/a.txt")));
    assert.equal(readFileSync(inMirror("files/docs/a.txt"), "utf8"), "a");
    const directory = { type: "directory", connection: world.options.connection, project: PROJECT, path: "/img" };
    const seen = await run("mpp.moveFile", directory, ["/assets"]);
    assert.equal(firstSelection(seen), "img");
    assert.equal(readFileSync(inMirror("files/assets/one.png"), "utf8"), "1");
    assert.ok(!existsSync(inMirror("files/img")));
    const refused = await run("mpp.moveFile", node("project"), []);
    assert.match(refused.errors.join(), /pick a file or directory/);
}
