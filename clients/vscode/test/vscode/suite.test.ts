import { strict as assert } from "node:assert";
import { join } from "node:path";
import { MppClient } from "mpp-client";
import * as vscode from "vscode";
import { ADMIN, PASSWORD, ServerProcess } from "../../../typescript/test/support/server-process.js";
import type { MppApi } from "../../src/extension.js";
import type { TreeNode } from "../../src/vscode/server-tree.js";

interface MochaGlobals {
    readonly suite: (name: string, body: () => void) => void;
    readonly suiteSetup: (body: () => Promise<void>) => void;
    readonly suiteTeardown: (body: () => Promise<void>) => void;
    readonly test: (name: string, body: () => Promise<void>) => void;
}

const { suite, suiteSetup, suiteTeardown, test } = globalThis as unknown as MochaGlobals;
const EXTENSION_ID = "christiancg.mpp-vscode";
const CONNECTION = "suite";
const PROJECT = "suite_shop";
const MINIMUM_NODE_MAJOR = 22;
const MINIMUM_NODE_MINOR = 12;

async function until<V>(read: () => Promise<V> | V, done: (value: V) => boolean, what: string): Promise<V> {
    const deadline = Date.now() + 30_000;
    let value = await read();
    while (!done(value)) {
        if (Date.now() > deadline) {
            throw new Error(`timed out waiting for ${what}`);
        }
        await new Promise((resolve) => setTimeout(resolve, 200));
        value = await read();
    }
    return value;
}

async function replaceText(uri: vscode.Uri, text: string): Promise<void> {
    const document = await vscode.workspace.openTextDocument(uri);
    await vscode.window.showTextDocument(document);
    const edit = new vscode.WorkspaceEdit();
    edit.replace(uri, new vscode.Range(0, 0, document.lineCount, 0), text);
    await vscode.workspace.applyEdit(edit);
    await document.save();
}

suite("MPP extension", () => {
    let server: ServerProcess;
    let client: MppClient;
    let api: MppApi;
    let root: string;

    async function source(name: string): Promise<string | undefined> {
        return (await client.project(PROJECT).procedures().list(true)).find((procedure) => procedure.name === name)
            ?.source;
    }

    suiteSetup(async () => {
        const extension = vscode.extensions.getExtension<MppApi>(EXTENSION_ID);
        assert.ok(extension, "the extension is installed");
        api = await extension.activate();
        server = await ServerProcess.start();
        client = await MppClient.connect({
            hosts: [{ host: "localhost", port: server.port }],
            credentials: { username: ADMIN, password: PASSWORD },
        });
        const project = client.project(PROJECT);
        await project.create();
        await project.procedures().save({ name: "hello", script: "return 'hello';" });
        root = join(vscode.workspace.workspaceFolders?.[0]?.uri.fsPath ?? "", PROJECT);
    });

    suiteTeardown(async () => {
        await vscode.workspace
            .getConfiguration("mpp")
            .update("connections", undefined, vscode.ConfigurationTarget.Global);
        await client.close();
        await server.stop();
    });

    test("the extension host runs a Node the client supports", async () => {
        const [major = 0, minor = 0] = process.versions.node.split(".").map(Number);
        assert.ok(
            major > MINIMUM_NODE_MAJOR || (major === MINIMUM_NODE_MAJOR && minor >= MINIMUM_NODE_MINOR),
            process.versions.node,
        );
        await Promise.resolve();
    });

    test("activates with no connection configured", async () => {
        assert.deepEqual(api.connections.profiles(), []);
        assert.deepEqual(api.mirrors.all(), []);
        await Promise.resolve();
    });

    test("pulls a project, pushes a saved edit, and reports a parse error at its line", async () => {
        await vscode.workspace
            .getConfiguration("mpp")
            .update(
                "connections",
                [{ name: CONNECTION, host: "localhost", port: server.port, username: ADMIN }],
                vscode.ConfigurationTarget.Global,
            );
        await api.connections.rememberPassword(CONNECTION, PASSWORD);
        await api.mirrors.create(root, CONNECTION, PROJECT);
        const types = await vscode.workspace.fs.readDirectory(vscode.Uri.file(join(root, ".mpp", "types")));
        assert.deepEqual(types.map(([name]) => name).sort(), [
            "mpp-buffer.d.ts",
            "mpp-crypto.d.ts",
            "mpp-events-util.d.ts",
            "mpp-fs.d.ts",
            "mpp-modules.d.ts",
            "mpp-stream.d.ts",
            "mpp-url.d.ts",
            "mpp-values.d.ts",
        ]);
        await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(root));
        const procedure = vscode.Uri.file(join(root, "procedures", "hello.js"));
        const pulled = await vscode.workspace.fs.readFile(procedure);
        assert.equal(Buffer.from(pulled).toString("utf8"), "return 'hello';");

        await replaceText(procedure, "return 'hello from the editor';");
        await until(
            () => source("hello"),
            (text) => text === "return 'hello from the editor';",
            "the saved edit to reach the server",
        );

        await replaceText(procedure, "return (;\n");
        const diagnostics = await until(
            () => vscode.languages.getDiagnostics(procedure).filter((diagnostic) => diagnostic.source === "MPP"),
            (found) => found.length > 0,
            "the refusal to show as a diagnostic",
        );
        const [first] = diagnostics;
        assert.ok(first);
        assert.equal(first.range.start.line, 0);
        assert.match(first.message, /400-13/);
        assert.equal(await source("hello"), "return 'hello from the editor';");
    });

    test("every mirror gets its own quick diff provider", async () => {
        const other = "suite_other";
        await client.project(other).create();
        await client.project(other).procedures().save({ name: "hello", script: "return 'other';" });
        await api.mirrors.create(join(root, "..", other), CONNECTION, other);
        await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(join(root, "..", other)));
        const toggles = await until(
            async () =>
                (await vscode.commands.getCommands(true)).filter((command) =>
                    command.startsWith("workbench.scm.action.toggleQuickDiffVisibility.mpp"),
                ),
            (found) => found.length >= 2,
            "a quick diff toggle for each mirror",
        );
        assert.equal(new Set(toggles).size, toggles.length);
        await client.project(other).drop();
    });

    test("a connection with no stored password asks for it instead of hanging", async () => {
        await api.connections.forgetPassword(CONNECTION);
        const connecting = api.connections
            .use(CONNECTION, (connected) => connected.listProjects())
            .then(
                () => "connected",
                (failure: unknown) => failure,
            );
        await new Promise((resolve) => setTimeout(resolve, 500));
        await vscode.commands.executeCommand("workbench.action.closeQuickOpen");
        const outcome = await Promise.race([
            connecting,
            new Promise((resolve) => {
                setTimeout(() => {
                    resolve("hung");
                }, 15_000);
            }),
        ]);
        assert.ok(outcome instanceof Error, String(outcome));
        assert.match(outcome.message, /no password given/);
        await api.connections.rememberPassword(CONNECTION, PASSWORD);
        assert.ok((await api.connections.use(CONNECTION, (connected) => connected.listProjects())).includes(PROJECT));
    });

    test("the Call lens command calls the procedure", async () => {
        const procedure = vscode.Uri.file(join(root, "procedures", "hello.js"));
        await replaceText(procedure, "return 'called';");
        await until(
            () => source("hello"),
            (text) => text === "return 'called';",
            "the fixed procedure to reach the server",
        );
        const calling = vscode.commands.executeCommand("mpp.callProcedure", procedure);
        await new Promise((resolve) => setTimeout(resolve, 500));
        await vscode.commands.executeCommand("workbench.action.acceptSelectedQuickOpenItem");
        await calling;
        const runs = await until(
            async () => (await client.project(PROJECT).listCollections()).includes("script_runs"),
            (present) => present,
            "the call to be recorded",
        );
        assert.ok(runs);
    });

    test("a collection shows its schema only when it has one, and the run history shows only its documents", async () => {
        const project = client.project(PROJECT);
        await project.collection("typed").create();
        await project.collection("typed").schema().save({ type: "object" });
        await project.collection("plain").create();
        const childrenOf = async (collection: string): Promise<string[]> => {
            const node: TreeNode = { type: "collection", connection: CONNECTION, project: PROJECT, collection };
            return (await api.tree.getChildren(node)).map((child) =>
                child.type === "message"
                    ? `message:${child.text}`
                    : child.type === "item"
                      ? `item:${child.item.kind}`
                      : child.type,
            );
        };
        assert.deepEqual(await childrenOf("typed"), ["item:schema", "triggers", "documents"]);
        assert.deepEqual(await childrenOf("plain"), ["message:no schema", "triggers", "documents"]);
        assert.deepEqual(await childrenOf("script_runs"), ["documents"]);
    });
});
