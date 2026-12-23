import { strict as assert } from "node:assert";
import { join } from "node:path";
import { EntrypointMethod, MiddlewarePhase, TriggerEvent } from "mpp-client";
import * as vscode from "vscode";
import { ItemKind } from "../../src/core/layout.js";
import type { TreeNode } from "../../src/vscode/server-tree.js";
import { until } from "./support/dap.js";
import { withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { PROCEDURE_NAMES } from "./support/sources.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({
    connection: "links_vs",
    projects: ["links_vs_shop"],
    sources: ["greet"],
    collections: ["orders"],
});
const PROCEDURE = PROCEDURE_NAMES.greet;
const DEFINITIONS = [
    "collections/orders/triggers/guard.json",
    "schedules/nightly.json",
    "entrypoints/hello.json",
    "middlewares/audit.json",
];

type ItemNode = Extract<TreeNode, { type: "item" }>;

function mirrored(path: string): vscode.Uri {
    return vscode.Uri.file(join(world.rootOf(world.project), path));
}

function remote(path: string): vscode.Uri {
    return vscode.Uri.from({ scheme: "mpp-remote", path: `/${world.options.connection}/${world.project}/${path}` });
}

async function links(uri: vscode.Uri): Promise<vscode.DocumentLink[]> {
    return (
        (await vscode.commands.executeCommand<vscode.DocumentLink[] | undefined>("vscode.executeLinkProvider", uri)) ??
        []
    );
}

async function definitionsAt(uri: vscode.Uri, position: vscode.Position): Promise<vscode.Uri[]> {
    const found =
        (await vscode.commands.executeCommand<(vscode.Location | vscode.LocationLink)[] | undefined>(
            "vscode.executeDefinitionProvider",
            uri,
            position,
        )) ?? [];
    return found.map((entry) => ("targetUri" in entry ? entry.targetUri : entry.uri));
}

async function nameIn(uri: vscode.Uri, name: string): Promise<vscode.Range> {
    const document = await vscode.workspace.openTextDocument(uri);
    const start = document.getText().indexOf(`"${name}"`) + 1;
    assert.ok(start > 0, `${uri.path} names ${name}`);
    return new vscode.Range(document.positionAt(start), document.positionAt(start + name.length));
}

async function treeItem(parent: TreeNode, name: string): Promise<ItemNode> {
    const children = await world.api.tree.getChildren(parent);
    const found = children.find((node): node is ItemNode => node.type === "item" && node.item.name === name);
    assert.ok(found, `${name} is listed`);
    return found;
}

async function seedDefinitions(): Promise<void> {
    const project = world.client.project(world.project);
    await project
        .collection("orders")
        .triggers()
        .save({ name: "guard", procedureName: PROCEDURE, events: [TriggerEvent.CREATED] });
    await project.schedules().save({ name: "nightly", procedureName: PROCEDURE, intervalMs: 3_600_000 });
    await project
        .entrypoints()
        .save({ name: "hello", method: EntrypointMethod.GET, path: "/hello", procedureName: PROCEDURE });
    await project.middlewares().save({ name: "audit", phase: MiddlewarePhase.INGRESS, procedureName: PROCEDURE });
    await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(world.rootOf(world.project)));
}

async function everyDefinitionLinksToTheMirroredProcedure(): Promise<void> {
    const procedure = world.file(PROCEDURE).toString();
    for (const path of DEFINITIONS) {
        const uri = mirrored(path);
        const range = await nameIn(uri, PROCEDURE);
        const found = await links(uri);
        assert.equal(found.length, 1, path);
        const [link] = found;
        assert.ok(link, path);
        assert.equal(link.target?.toString(), procedure, path);
        assert.ok(link.range.isEqual(range), path);
        assert.deepEqual((await definitionsAt(uri, range.start.translate(0, 2))).map(String), [procedure], path);
        assert.deepEqual(await definitionsAt(uri, new vscode.Position(0, 0)), [], path);
    }
}

async function linksAfterRenaming(to: string): Promise<{ links: vscode.DocumentLink[]; definitions: vscode.Uri[] }> {
    const uri = mirrored("schedules/nightly.json");
    const editor = await vscode.window.showTextDocument(uri);
    const range = await nameIn(uri, PROCEDURE);
    await editor.edit((edit) => {
        edit.replace(range, to);
    });
    try {
        return { links: await links(uri), definitions: await definitionsAt(uri, range.start.translate(0, 1)) };
    } finally {
        await vscode.commands.executeCommand("workbench.action.files.revert");
        await vscode.commands.executeCommand("workbench.action.closeActiveEditor");
    }
}

async function aProcedureOnlyOnTheServerOpensFromTheServer(): Promise<void> {
    await world.client.project(world.project).procedures().save({ name: "server_only", script: "return 1;\n" });
    const found = await linksAfterRenaming("server_only");
    const expected = `mpp-remote:/${world.options.connection}/${world.project}/procedures/server_only.js`;
    assert.deepEqual(
        found.links.map((link) => link.target?.toString(true)),
        [expected],
    );
    assert.deepEqual(
        found.definitions.map((uri) => uri.toString(true)),
        [expected],
    );
}

async function aProcedureThatExistsNowhereGetsNoLink(): Promise<void> {
    const found = await linksAfterRenaming("elsewhere");
    assert.deepEqual(found.links, []);
    assert.deepEqual(found.definitions, []);
}

suite("procedure links", () => {
    suiteSetup(async () => {
        await world.setUp();
        await seedDefinitions();
    });
    suiteTeardown(() => world.tearDown());

    test(
        "each definition's procedureName links to the procedure in the mirror",
        everyDefinitionLinksToTheMirroredProcedure,
    );

    test("a procedure the mirror doesn't hold links to its server copy", aProcedureOnlyOnTheServerOpensFromTheServer);

    test("a procedure that exists nowhere gets no link and no definition", aProcedureThatExistsNowhereGetsNoLink);

    test("a definition opened from the server links to the mirror's procedure", async () => {
        const uri = remote("collections/orders/triggers/guard.json");
        await vscode.window.showTextDocument(uri);
        const [link] = await links(uri);
        assert.equal(link?.target?.toString(), world.file(PROCEDURE).toString());
        await vscode.commands.executeCommand("workbench.action.closeActiveEditor");
    });

    test("a procedure's own source gets no procedure links", async () => {
        assert.deepEqual(await links(world.file(PROCEDURE)), []);
        assert.deepEqual(await links(remote(`procedures/${PROCEDURE}.js`)), []);
    });

    test("Go to Procedure opens the procedure of a tree row", async () => {
        const connection = world.options.connection;
        const schedules: TreeNode = { type: "group", connection, project: world.project, group: "schedules" };
        const triggers: TreeNode = { type: "triggers", connection, project: world.project, collection: "orders" };
        for (const node of [await treeItem(schedules, "nightly"), await treeItem(triggers, "guard")]) {
            await vscode.commands.executeCommand("workbench.action.closeAllEditors");
            await vscode.commands.executeCommand("mpp.goToProcedure", node);
            await until(
                () => vscode.window.activeTextEditor?.document.uri.fsPath,
                (path) => path === world.pathOf(world.project, PROCEDURE),
                `${node.item.name}'s procedure to open`,
            );
        }
    });

    test("Go to Procedure says so when a row names no procedure or one that does not exist", async () => {
        const node: ItemNode = {
            type: "item",
            connection: world.options.connection,
            project: world.project,
            item: { kind: ItemKind.SCHEDULE, name: "bare" },
            info: {},
        };
        const seen = await withAnswers([], () => vscode.commands.executeCommand("mpp.goToProcedure", node));
        assert.deepEqual(seen.errors, ["schedule bare names no procedure."]);
        const dangling = { ...node, info: { procedureName: "elsewhere" } };
        const refused = await withAnswers([], () => vscode.commands.executeCommand("mpp.goToProcedure", dangling));
        assert.deepEqual(refused.errors, [`Procedure elsewhere does not exist in ${world.project}.`]);
    });
});
