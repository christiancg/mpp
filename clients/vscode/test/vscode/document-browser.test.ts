import { strict as assert } from "node:assert";
import { join } from "node:path";
import { field } from "mpp-client";
import * as vscode from "vscode";
import type { BrowseForm, BrowserReply, PageReply } from "../../src/core/browser-messages.js";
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
    return { conditions: [], match: "all", sort: { field: "_id", order: "ASC" }, limit: 2, ...overrides };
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
    await orders.saveAll([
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
            .create(READER, READER_PASSWORD, { projects: { [world.project]: "READ" } });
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
        const shipped = form({ conditions: [{ field: "status", operator: "=", value: "shipped" }], limit: 10 });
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
        const shipped = form({ conditions: [{ field: "status", operator: "=", value: "shipped" }], limit: 10 });
        const unfiltered = await world.api.documents.handle(target(), { kind: "deleteMatching", ...form(), patch: "" });
        assert.deepEqual(unfiltered, { kind: "failure", message: "Delete Matching needs at least one condition" });
        let updated: BrowserReply | undefined;
        const update = await withAnswers(["Update"], async () => {
            updated = await world.api.documents.handle(target(), {
                kind: "updateMatching",
                ...shipped,
                patch: '{"archived": true}',
            });
        });
        assert.deepEqual(update.warnings, ['Update 2 documents of orders with "{\\"archived\\": true}"?']);
        assert.equal(page(updated ?? { kind: "done" }).notice, "updated 2 documents");
        assert.equal((await world.client.project(world.project).collection("orders").findById("o2"))?.archived, true);
        let deleted: BrowserReply | undefined;
        const removal = await withAnswers(["Delete"], async () => {
            deleted = await world.api.documents.handle(target(), { kind: "deleteMatching", ...shipped, patch: "" });
        });
        assert.deepEqual(removal.warnings, ["Delete 2 documents from orders?"]);
        assert.equal(page(deleted ?? { kind: "done" }).matching, 0);
        assert.equal(page(await browse({ limit: 10 })).matching, 3);
        await seed();
    });

    test("pipeline mode answers rows for an admin and explains the permission to a reader", async () => {
        const text = JSON.stringify([{ type: "COUNT" }]);
        const reply = await world.api.documents.handle(target(), { kind: "pipeline", text });
        assert.ok(reply.kind === "pipeline");
        assert.deepEqual(reply.table?.cells, [["5"]]);
        const refused = await world.api.documents.handle(target(READER), { kind: "pipeline", text });
        assert.ok(refused.kind === "failure");
        assert.match(refused.message, /needs script RUN on browse_vs/);
        assert.deepEqual(page(await browse({ limit: 10 }, 0, READER)).table.ids, ["o1", "o2", "o3", "o4", "o5"]);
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
