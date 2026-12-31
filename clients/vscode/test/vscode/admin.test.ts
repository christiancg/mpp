import { strict as assert } from "node:assert";
import { statSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { MppClient, TriggerEvent, TriggerTiming } from "mpp-client";
import * as vscode from "vscode";
import type { TreeNode } from "../../src/vscode/server-tree.js";
import { until } from "./support/dap.js";
import { firstInput, withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({
    connection: "admin_vs",
    projects: ["admin_vs_shop"],
    sources: [],
    collections: ["orders"],
});
const READER = "admin_vs_reader";
const READER_PASSWORD = "Reader-Pass-6hN1";
const CAROL = "admin_vs_carol";
const CAROL_FIRST = "Carol-First-8pL4";
const CAROL_SECOND = "Carol-Second-1xZ9";

type UserNode = Extract<TreeNode, { type: "user" }>;

async function connectionChildren(connection: string): Promise<TreeNode[]> {
    return world.api.tree.getChildren({ type: "connection", connection });
}

async function userNode(username: string): Promise<UserNode> {
    const users = await world.api.tree.getChildren({ type: "users", connection: world.options.connection });
    const found = users.find((node): node is UserNode => node.type === "user" && node.username === username);
    assert.ok(found, `${username} is listed`);
    return found;
}

async function canConnect(username: string, password: string): Promise<boolean> {
    try {
        const client = await MppClient.connect({
            hosts: [{ host: "localhost", port: world.server.port }],
            credentials: { username, password },
        });
        await client.close();
        return true;
    } catch {
        return false;
    }
}

async function serverGrants(username: string) {
    return (await world.client.admin().users().list()).find((user) => user.username === username);
}

async function testTriggerLens(): Promise<void> {
    const project = world.client.project(world.project);
    await project.procedures().save({
        name: "require_total",
        source: 'export default function (document) {\n  if (document.total == null) { throw new Error("total missing"); }\n  return true;\n}',
    });
    await project
        .collection("orders")
        .triggers()
        .save({
            name: "guard",
            procedureName: "require_total",
            events: [TriggerEvent.CREATED],
            timing: TriggerTiming.BEFORE,
        });
    const root = world.rootOf(world.project);
    await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(root));
    const uri = vscode.Uri.file(join(root, "collections", "orders", "triggers", "guard.json"));
    await vscode.window.showTextDocument(uri);
    const lenses = await vscode.commands.executeCommand<vscode.CodeLens[]>("vscode.executeCodeLensProvider", uri);
    const lens = lenses.find((candidate) => candidate.command?.title.includes("Test") === true);
    assert.equal(lens?.command?.command, "mpp.testTrigger");
    const seen = await withAnswers([TriggerEvent.CREATED, '{"_id": "t1", "total": 3}'], () =>
        vscode.commands.executeCommand("mpp.testTrigger", uri),
    );
    assert.deepEqual(seen.errors, []);
    assert.deepEqual(seen.picks[0], [TriggerEvent.CREATED]);
    const result = await until(
        () => vscode.window.activeTextEditor?.document,
        (document) => document?.uri.scheme === "mpp-response",
        "the trigger test result",
    );
    assert.match(result?.getText() ?? "", /"decision"/);
}

async function sharedModuleFromMirror(): Promise<void> {
    const root = world.rootOf(world.project);
    writeFileSync(join(root, "notes.txt"), "pick this mirror\n");
    await vscode.window.showTextDocument(vscode.Uri.file(join(root, "notes.txt")));
    await withAnswers(["admin_vs_lib", `Only ${world.project}`], () =>
        vscode.commands.executeCommand("mpp.newSharedModule"),
    );
    const again = await withAnswers([undefined], () => vscode.commands.executeCommand("mpp.newSharedModule"));
    assert.equal(
        firstInput(again).validateInput?.("admin_vs_lib"),
        "shared/admin_vs_lib already exists: edit it in the mirror instead",
    );
    assert.equal(firstInput(again).validateInput?.("bad name"), "3 to 64 letters, digits, _ and -");
    assert.equal(firstInput(again).validateInput?.("admin_vs_other"), undefined);
    const path = join(root, "shared", "admin_vs_lib.js");
    assert.equal(statSync(path).mode & 0o777, 0o644);
    writeFileSync(path, "export const answer = 42;\n");
    const pushed = await withAnswers([], () => vscode.commands.executeCommand("mpp.pushFile", vscode.Uri.file(path)));
    assert.deepEqual(pushed.errors, []);
    const saved = (await world.client.sharedModules().list({ includeSource: true })).find(
        (module) => module.name === "admin_vs_lib",
    );
    assert.ok(saved);
    assert.equal(saved.source, "export const answer = 42;\n");
    assert.deepEqual(saved.projects, [world.project]);
    await world.client.sharedModules().delete("admin_vs_lib");
}

suite("admin commands", () => {
    suiteSetup(async () => {
        await world.setUp();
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

    test("only an admin sees the Users node", async () => {
        assert.ok((await connectionChildren(world.options.connection)).some((node) => node.type === "users"));
        assert.equal(
            (await connectionChildren(READER)).some((node) => node.type === "users"),
            false,
        );
    });

    test("a user is created, given a new password and deleted through the dialogs", async () => {
        const created = await withAnswers([CAROL, CAROL_FIRST, CAROL_FIRST, "User"], () =>
            vscode.commands.executeCommand("mpp.newUser", { type: "users", connection: world.options.connection }),
        );
        assert.deepEqual(created.errors, []);
        assert.equal(firstInput(created).validateInput?.("bad name"), "3 to 64 letters, digits, _ and -");
        assert.equal(created.inputs[1]?.validateInput?.("short"), "at least 8 characters");
        assert.equal(created.inputs[2]?.validateInput?.("other"), "the passwords differ");
        assert.ok(await canConnect(CAROL, CAROL_FIRST));

        const carol = await userNode(CAROL);
        assert.equal(world.api.tree.getTreeItem(carol).contextValue, "user");
        await withAnswers([CAROL_SECOND, CAROL_SECOND], () =>
            vscode.commands.executeCommand("mpp.setUserPassword", carol),
        );
        assert.ok(await canConnect(CAROL, CAROL_SECOND));
        assert.equal(await canConnect(CAROL, CAROL_FIRST), false);

        await withAnswers([undefined], () => vscode.commands.executeCommand("mpp.deleteUser", carol));
        assert.ok(await serverGrants(CAROL));
        const deleted = await withAnswers(["Delete"], () => vscode.commands.executeCommand("mpp.deleteUser", carol));
        assert.deepEqual(deleted.warnings, [`Delete the user ${CAROL} from ${world.options.connection}?`]);
        assert.equal(await serverGrants(CAROL), undefined);
    });

    test("the permissions document is edited and saved, and a bad one is refused", async () => {
        await world.client.admin().users().create(CAROL, CAROL_FIRST);
        await vscode.commands.executeCommand("mpp.editPermissions", await userNode(CAROL));
        const editor = await until(
            () => vscode.window.activeTextEditor,
            (active) => active?.document.uri.scheme === "mpp-user",
            "the permissions document",
        );
        assert.ok(editor);
        assert.deepEqual(JSON.parse(editor.document.getText()), {
            admin: false,
            globalPermissions: [],
            projectPermissions: {},
            collectionPermissions: {},
            scriptPermissions: {},
        });
        const replace = async (text: string): Promise<boolean> => {
            const whole = new vscode.Range(0, 0, editor.document.lineCount, 0);
            await editor.edit((edit) => {
                edit.replace(whole, text);
            });
            return editor.document.save();
        };
        assert.ok(await replace(JSON.stringify({ projectPermissions: { [world.project]: "READ_WRITE" } })));
        assert.deepEqual((await serverGrants(CAROL))?.projectPermissions, { [world.project]: "READ_WRITE" });
        assert.equal(await replace(JSON.stringify({ projectPermissions: { [world.project]: "WRITE" } })), false);
        assert.deepEqual((await serverGrants(CAROL))?.projectPermissions, { [world.project]: "READ_WRITE" });
        await vscode.commands.executeCommand("workbench.action.revertAndCloseActiveEditor");
    });

    test("an admin sets a project's owners", async () => {
        const project = { type: "project", connection: world.options.connection, project: world.project };
        const seen = await withAnswers([[{ label: CAROL }]], () =>
            vscode.commands.executeCommand("mpp.setOwners", project),
        );
        const offered = seen.picks[0] as { label: string; picked: boolean }[];
        assert.ok(offered.some((item) => item.label === CAROL && !item.picked));
        assert.deepEqual((await serverGrants(CAROL))?.ownedProjects, [world.project]);
        const again = await withAnswers([[]], () => vscode.commands.executeCommand("mpp.setOwners", project));
        assert.ok((again.picks[0] as { label: string; picked: boolean }[]).some((i) => i.label === CAROL && i.picked));
        assert.deepEqual((await serverGrants(CAROL))?.ownedProjects, []);
    });

    test("a user changes their own password and the stored one follows", async () => {
        await world.addConnection(
            { name: CAROL, host: "localhost", port: world.server.port, username: CAROL },
            CAROL_FIRST,
        );
        const changed = await withAnswers([CAROL_FIRST, CAROL_SECOND, CAROL_SECOND], () =>
            vscode.commands.executeCommand("mpp.changeMyPassword", { type: "connection", connection: CAROL }),
        );
        assert.deepEqual(changed.errors, []);
        assert.deepEqual(changed.infos, [`Changed the password of ${CAROL} on ${CAROL}.`]);
        assert.ok(await canConnect(CAROL, CAROL_SECOND));
        await world.api.connections.reset(CAROL);
        assert.ok((await connectionChildren(CAROL)).every((node) => node.type !== "message"));
    });

    test("drops ask for the typed name and a wrong one drops nothing", async () => {
        await world.client.project(world.project).collection("scratch").create();
        const collection = {
            type: "collection",
            connection: world.options.connection,
            project: world.project,
            collection: "scratch",
        };
        const wrong = await withAnswers(["scrat"], () =>
            vscode.commands.executeCommand("mpp.dropCollection", collection),
        );
        assert.equal(firstInput(wrong).validateInput?.("scrat"), "type scratch exactly");
        assert.ok((await world.client.project(world.project).listCollections()).includes("scratch"));
        await withAnswers(["scratch"], () => vscode.commands.executeCommand("mpp.dropCollection", collection));
        assert.equal((await world.client.project(world.project).listCollections()).includes("scratch"), false);

        await world.client.project("admin_vs_gone").create();
        const project = { type: "project", connection: world.options.connection, project: "admin_vs_gone" };
        const dropped = await withAnswers(["admin_vs_gone"], () =>
            vscode.commands.executeCommand("mpp.dropProject", project),
        );
        assert.deepEqual(dropped.infos, ["Dropped admin_vs_gone."]);
        assert.equal((await world.client.listProjects()).includes("admin_vs_gone"), false);
    });

    test("reindex offers the indexed fields and rebuilds the chosen one", async () => {
        const orders = world.client.project(world.project).collection("orders");
        await orders.indexes().create("total");
        const collection = {
            type: "collection",
            connection: world.options.connection,
            project: world.project,
            collection: "orders",
        };
        const seen = await withAnswers(["total"], () => vscode.commands.executeCommand("mpp.reindex", collection));
        assert.deepEqual(seen.picks[0], ["All indexed fields", "total", "Primary key"]);
        assert.deepEqual(seen.errors, []);
    });

    test("the Test lens runs a trigger against a sample document", testTriggerLens);

    test("an admin creates and pushes a shared module from the mirror", sharedModuleFromMirror);
});
