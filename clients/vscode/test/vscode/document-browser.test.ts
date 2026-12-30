import { strict as assert } from "node:assert";
import { join } from "node:path";
import { field } from "mpp-client";
import * as vscode from "vscode";
import type { BrowseForm, BrowserReply, PageReply } from "../../src/core/browser-messages.js";
import { BrowserLive } from "../../src/vscode/browser-live.js";
import type { BrowserTarget } from "../../src/vscode/document-browser.js";
import { until } from "./support/dap.js";
import { withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({ connection: "browser", projects: ["browse_vs"], sources: [], collections: ["orders"] });
const READER = "browse_vs_reader";
const READER_PASSWORD = "Reader-Pass-2wK7";
const TEMPORARY = "browse_vs_temporary";

function target(connection = world.options.connection): BrowserTarget {
    return { connection, project: world.project, collection: "orders" };
}

function form(overrides: Partial<BrowseForm> = {}): BrowseForm {
    return { conditions: [], match: "all", sort: { field: "_id", order: "ASC" }, pageSize: 2, ...overrides };
}

function page(reply: BrowserReply): PageReply {
    assert.ok(reply.kind === "page", JSON.stringify(reply));
    return reply;
}

function browse(overrides: Partial<BrowseForm> = {}, skip = 0, connection?: string): Promise<BrowserReply> {
    return world.api.documents.handle(target(connection), { kind: "browse", ...form(overrides), skip });
}

async function seed(): Promise<void> {
    const orders = world.client.project(world.project).collection("orders");
    await orders.deleteWhere(field("_id").ne(""));
    await orders.bulkSave([
        { _id: "o1", status: "open", total: 5 },
        { _id: "o2", status: "shipped", total: 12 },
        { _id: "o3", status: "open", total: 30 },
        { _id: "o4", status: "shipped", total: 1 },
        { _id: "o5", status: "cancelled", total: 0 },
    ]);
}

suite("document browser", () => {
    suiteSetup(async () => {
        await world.setUp();
        await seed();
        await world.client
            .admin()
            .users()
            .create(READER, READER_PASSWORD, { projectPermissions: { [world.project]: "READ" } });
        await world.addConnection(
            { name: READER, host: "localhost", port: world.server.port, username: READER },
            READER_PASSWORD,
        );
    });

    suiteTeardown(() => world.tearDown());

    test("Browse Documents opens one panel per collection and reuses it", async () => {
        const node = { type: "collection", ...target() };
        await vscode.commands.executeCommand("mpp.browseDocuments", node);
        await vscode.commands.executeCommand("mpp.browseDocuments", { ...node, type: "documents" });
        assert.equal(world.api.documents.openKeys().length, 1);
    });

    test("pages walk the collection with the matching count, and the form is kept", async () => {
        const first = page(await browse());
        assert.deepEqual(first.table.ids, ["o1", "o2"]);
        assert.equal(first.matching, 5);
        assert.equal(first.hasMore, true);
        const third = page(await browse({}, 4));
        assert.deepEqual(third.table.ids, ["o5"]);
        assert.equal(third.hasMore, false);
        const shipped = form({ conditions: [{ field: "status", operator: "=", value: "shipped" }], pageSize: 10 });
        const filtered = page(await browse(shipped));
        assert.deepEqual(filtered.table.ids, ["o2", "o4"]);
        assert.equal(filtered.matching, 2);
        assert.deepEqual(world.api.documents.formOf(target()), shipped);
        const refused = await browse({ conditions: [{ field: "", operator: "=", value: "1" }] });
        assert.deepEqual(refused, { kind: "failure", message: "condition 1 (): the field is empty" });
    });

    test("a row opens read-only, or in the mirror for editing", async () => {
        assert.deepEqual(await world.api.documents.handle(target(), { kind: "open", id: "o1" }), { kind: "done" });
        const opened = await until(
            () => vscode.window.activeTextEditor?.document,
            (document) => document?.uri.scheme === "mpp-remote",
            "the remote document",
        );
        assert.match(opened?.getText() ?? "", /"total": 5/);
        await world.api.documents.handle(target(), { kind: "edit", id: "o2" });
        const edited = await until(
            () => vscode.window.activeTextEditor?.document.uri.fsPath,
            (path) => path === join(world.rootOf(world.project), "data", "orders", "o2.json"),
            "the mirrored document",
        );
        assert.ok(edited);
    });

    test("a row is deleted only once confirmed", async () => {
        const cancelled = await withAnswers([undefined], () =>
            world.api.documents.handle(target(), { kind: "delete", id: "o5" }),
        );
        assert.deepEqual(cancelled.warnings, ["Delete o5 from orders?"]);
        assert.ok(await world.client.project(world.project).collection("orders").findById("o5"));
        let reply: BrowserReply | undefined;
        await withAnswers(["Delete"], async () => {
            reply = await world.api.documents.handle(target(), { kind: "delete", id: "o5" });
        });
        assert.equal(page(reply ?? { kind: "done" }).notice, "deleted o5");
        assert.equal(await world.client.project(world.project).collection("orders").findById("o5"), undefined);
        await seed();
    });

    test("bulk changes need a condition and are confirmed with the count", async () => {
        const shipped = form({ conditions: [{ field: "status", operator: "=", value: "shipped" }], pageSize: 10 });
        const unfiltered = await world.api.documents.handle(target(), {
            kind: "deleteMatching",
            ...form(),
            fields: "",
        });
        assert.deepEqual(unfiltered, { kind: "failure", message: "Delete Matching needs at least one condition" });
        let updated: BrowserReply | undefined;
        const update = await withAnswers(["Update"], async () => {
            updated = await world.api.documents.handle(target(), {
                kind: "updateMatching",
                ...shipped,
                fields: '{"archived": true}',
            });
        });
        assert.deepEqual(update.warnings, ['Update 2 documents of orders with "{\\"archived\\": true}"?']);
        assert.equal(page(updated ?? { kind: "done" }).notice, "updated 2 documents");
        assert.equal((await world.client.project(world.project).collection("orders").findById("o2"))?.archived, true);
        let deleted: BrowserReply | undefined;
        const removal = await withAnswers(["Delete"], async () => {
            deleted = await world.api.documents.handle(target(), { kind: "deleteMatching", ...shipped, fields: "" });
        });
        assert.deepEqual(removal.warnings, ["Delete 2 documents from orders?"]);
        assert.equal(page(deleted ?? { kind: "done" }).matching, 0);
        assert.equal(page(await browse({ pageSize: 10 })).matching, 3);
        await seed();
    });

    test("pipeline mode answers rows for an admin and for a reader with only READ", async () => {
        const text = JSON.stringify([{ type: "COUNT" }]);
        const reply = await world.api.documents.handle(target(), { kind: "pipeline", text });
        assert.ok(reply.kind === "pipeline");
        assert.deepEqual(reply.table?.cells, [["5"]]);
        const read = await world.api.documents.handle(target(READER), { kind: "pipeline", text });
        assert.ok(read.kind === "pipeline");
        assert.deepEqual(read.table?.cells, [["5"]]);
        assert.deepEqual(page(await browse({ pageSize: 10 }, 0, READER)).table.ids, ["o1", "o2", "o3", "o4", "o5"]);
    });

    test("Explain shows the analysis in both modes", explainBothModes);

    test("New Document runs the tree's New Document for this collection", async () => {
        const seen = await withAnswers(["o9"], () =>
            world.api.documents.handle(target(), { kind: "newDocument", ...form() }),
        );
        assert.match(seen.inputs[0]?.prompt ?? "", /_id of the new document in orders/);
        const path = join(world.rootOf(world.project), "data", "orders", "o9.json");
        await until(
            () => vscode.window.activeTextEditor?.document.uri.fsPath,
            (opened) => opened === path,
            "the new document",
        );
    });

    test("Live follows the filter until it is turned off or the panel closes", followLive);

    test("Live reports a change another client saves, and a re-follow replaces the old subscription", async () => {
        const live = new BrowserLive(world.api.connections);
        let changes = 0;
        const stopped: string[] = [];
        const listener = {
            onChange: () => {
                changes += 1;
                return Promise.resolve();
            },
            onStopped: (reason: string) => {
                stopped.push(reason);
                return Promise.resolve();
            },
        };
        await live.follow("orders", target(), form(), listener);
        await Promise.all([1, 2].map(() => live.follow("orders", target(), form(), listener)));
        await new Promise((resolve) => setTimeout(resolve, 500));
        assert.deepEqual(live.keys(), ["orders"]);
        await world.client.project(world.project).collection("orders").save({ _id: "o1", status: "open", total: 6 });
        await until(
            () => changes,
            (count) => count > 0,
            "the live change",
        );
        await live.stop("orders");
        assert.deepEqual(live.keys(), []);
        assert.deepEqual(stopped, []);
        await seed();
    });

    test("a panel closes when its connection is removed", async () => {
        await world.addConnection(
            { name: TEMPORARY, host: "localhost", port: world.server.port, username: READER },
            READER_PASSWORD,
        );
        world.api.documents.open(target(TEMPORARY));
        assert.equal(world.api.documents.openKeys().filter((key) => key.includes(TEMPORARY)).length, 1);
        const configuration = vscode.workspace.getConfiguration("mpp");
        const kept = configuration.get<{ name: string }[]>("connections", []).filter((c) => c.name !== TEMPORARY);
        await configuration.update("connections", kept, vscode.ConfigurationTarget.Global);
        await until(
            () => world.api.documents.openKeys().filter((key) => key.includes(TEMPORARY)).length,
            (count) => count === 0,
            "the panel to close",
        );
    });
});

async function explainBothModes(): Promise<void> {
    const shipped = form({ conditions: [{ field: "status", operator: "=", value: "shipped" }] });
    const byForm = await world.api.documents.handle(target(), { kind: "explain", ...shipped, pipeline: undefined });
    assert.ok(byForm.kind === "explain", JSON.stringify(byForm));
    assert.equal((JSON.parse(byForm.analysis) as { results: unknown[] }).results.length, 2);
    const pipeline = JSON.stringify([{ type: "COUNT" }]);
    const byPipeline = await world.api.documents.handle(target(READER), { kind: "explain", ...form(), pipeline });
    assert.ok(byPipeline.kind === "explain", JSON.stringify(byPipeline));
    assert.match(byPipeline.analysis, /"documentsScanned"/);
    const refused = await world.api.documents.handle(target(), { kind: "explain", ...form(), pipeline: "{}" });
    assert.ok(refused.kind === "failure");
    assert.match(refused.message, /not an array/);
}

async function followLive(): Promise<void> {
    const node = { type: "collection", ...target() };
    await vscode.commands.executeCommand("mpp.browseDocuments", node);
    const key = JSON.stringify([world.options.connection, world.project, "orders"]);
    const following = (): Promise<string[]> =>
        until(
            () => world.api.documents.liveKeys(),
            (keys) => keys.length === 1 && keys[0] === key,
            "live to follow the panel",
        );
    const on = await world.api.documents.handle(target(), { kind: "live", ...form(), on: true });
    assert.deepEqual(on, { kind: "live", on: true, notice: undefined });
    await following();
    await world.api.documents.handle(target(), { kind: "browse", ...form({ pageSize: 3 }), skip: 0 });
    await following();
    const off = await world.api.documents.handle(target(), { kind: "live", ...form(), on: false });
    assert.deepEqual(off, { kind: "live", on: false, notice: undefined });
    assert.deepEqual(world.api.documents.liveKeys(), []);
    await world.api.documents.handle(target(), { kind: "live", ...form(), on: true });
    await vscode.commands.executeCommand("workbench.action.closeAllEditors");
    await until(
        () => world.api.documents.liveKeys(),
        (keys) => keys.length === 0,
        "live to stop with the panel",
    );
}
