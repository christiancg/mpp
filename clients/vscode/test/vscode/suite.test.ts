import { strict as assert } from "node:assert";
import { statSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { MppClient } from "mpp-client";
import * as vscode from "vscode";
import { ADMIN, PASSWORD, ServerProcess } from "../../../typescript/test/support/server-process.js";
import type { MppApi } from "../../src/extension.js";
import { REMOTE_SCHEME } from "../../src/vscode/remote-documents.js";
import { SHOW_HIDDEN_SOURCE, type TreeNode } from "../../src/vscode/server-tree.js";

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
const LINES_CHECKED_BY_REGION = 600;
const SHARED_SOURCE = "export const one = 1;\nexport function double(n = 0) { return n * 2; }\n";
const SERVICE_SOURCE = "export async function ping() { return 'pong'; }\n";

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

async function editText(uri: vscode.Uri, text: string): Promise<vscode.TextDocument> {
    const document = await vscode.workspace.openTextDocument(uri);
    await vscode.window.showTextDocument(document);
    const edit = new vscode.WorkspaceEdit();
    edit.replace(uri, new vscode.Range(0, 0, document.lineCount, 0), text);
    await vscode.workspace.applyEdit(edit);
    return document;
}

async function replaceText(uri: vscode.Uri, text: string): Promise<void> {
    await (await editText(uri, text)).save();
}

function mppMarkers(uri: vscode.Uri): vscode.Diagnostic[] {
    return vscode.languages.getDiagnostics(uri).filter((diagnostic) => diagnostic.source === "MPP");
}

async function checkMarkersClear(root: string, procedure: vscode.Uri): Promise<void> {
    await replaceText(procedure, "return 'hello from the editor';");
    await until(
        () => mppMarkers(procedure),
        (found) => found.length === 0,
        "the marker to clear once in sync",
    );

    const scratch = vscode.Uri.file(join(root, "procedures", "suite_scratch.js"));
    await vscode.workspace.fs.writeFile(scratch, Buffer.from("return 1;"));
    await replaceText(scratch, "return (;\n");
    await until(
        () => mppMarkers(scratch),
        (found) => found.length > 0,
        "the refusal of the new procedure",
    );
    await vscode.commands.executeCommand("workbench.action.closeActiveEditor");
    await vscode.workspace.fs.delete(scratch);
    await until(
        () => mppMarkers(scratch),
        (found) => found.length === 0,
        "the marker to clear once deleted",
    );
}

function typeErrors(uri: vscode.Uri): string[] {
    return vscode.languages
        .getDiagnostics(uri)
        .filter((diagnostic) => diagnostic.source !== "MPP" && diagnostic.severity === vscode.DiagnosticSeverity.Error)
        .map((diagnostic) => diagnostic.message);
}

async function checkTypeErrors(root: string): Promise<void> {
    const procedure = vscode.Uri.file(join(root, "procedures", "suite_types.js"));
    await vscode.workspace.fs.writeFile(procedure, Buffer.from("return 1;"));
    for (const padding of ["", "\n".repeat(LINES_CHECKED_BY_REGION)]) {
        await editText(procedure, `import db from "db";\nreturn db.findById(db.name, "users", 5);\n${padding}`);
        const found = await until(
            () => typeErrors(procedure),
            (markers) => markers.length > 0,
            "the type error of a wrong argument",
        );
        assert.deepEqual(found, ["Argument of type 'number' is not assignable to parameter of type 'string'."]);
        await editText(procedure, `import db from "db";\nreturn db.findById(db.name, "users", "5");\n${padding}`);
        await until(
            () => typeErrors(procedure),
            (markers) => markers.length === 0,
            "the type error to clear, with a top-level return left",
        );
    }
    await vscode.commands.executeCommand("workbench.action.revertAndCloseActiveEditor");
    await vscode.workspace.fs.delete(procedure);
}

async function checkSharedModule(api: MppApi, client: MppClient, root: string): Promise<void> {
    await client.sharedModules().save({
        name: "suite_lib",
        source: SHARED_SOURCE,
        description: "helpers",
        projects: [PROJECT],
    });
    const group: TreeNode = { type: "group", connection: CONNECTION, project: PROJECT, group: "sharedModules" };
    const [node, ...others] = await api.tree.getChildren(group);
    assert.ok(node?.type === "item");
    assert.deepEqual(others, []);
    assert.deepEqual(node.item, { kind: "sharedModule", name: "suite_lib" });
    const treeItem = api.tree.getTreeItem(node);
    const tooltip = treeItem.tooltip instanceof vscode.MarkdownString ? treeItem.tooltip.value : "";
    assert.match(tooltip, /helpers/);
    assert.match(tooltip, new RegExp(`shared with\\*\\*: ${PROJECT}`));
    assert.equal(treeItem.contextValue, "sharedModule");
    const hiddenNode: TreeNode = { ...node, info: { name: "suite_lib", version: 1 } };
    assert.equal(api.tree.getTreeItem(hiddenNode).command?.command, SHOW_HIDDEN_SOURCE);
    await vscode.commands.executeCommand(SHOW_HIDDEN_SOURCE, hiddenNode);
    const remote = treeItem.command?.arguments?.[0] as vscode.Uri;
    assert.equal(remote.scheme, REMOTE_SCHEME);
    const opened = await vscode.workspace.openTextDocument(remote);
    assert.equal(opened.getText(), SHARED_SOURCE);
    assert.equal(opened.languageId, "javascript");
    assert.notEqual(vscode.workspace.fs.isWritableFileSystem(REMOTE_SCHEME), true);

    await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(root));
    const shared = join(root, "shared", "suite_lib.js");
    await until(
        () => statSync(shared, { throwIfNoEntry: false })?.mode,
        (mode) => mode !== undefined,
        "the shared module to be pulled",
    );
    assert.equal(statSync(shared).mode & 0o777, 0o644);

    const importer = vscode.Uri.file(join(root, "procedures", "uses_lib.js"));
    const importing = 'import { double } from "shared/suite_lib";\nreturn double(2);\n';
    writeFileSync(importer.fsPath, importing);
    const document = await vscode.workspace.openTextDocument(importer);
    await vscode.window.showTextDocument(document);
    const inBraces = document.positionAt(importing.indexOf("double"));
    const completions = await until(
        async () =>
            await vscode.commands.executeCommand<vscode.CompletionList>(
                "vscode.executeCompletionItemProvider",
                importer,
                inBraces,
            ),
        (list) => list.items.some((item) => (typeof item.label === "string" ? item.label : item.label.label) === "one"),
        "the shared module's exports to complete",
    );
    assert.ok(completions.items.length > 0);
    const call = document.positionAt(importing.indexOf("double(2)") + 1);
    const definitions = await until(
        async () =>
            await vscode.commands.executeCommand<(vscode.Location | vscode.LocationLink)[]>(
                "vscode.executeDefinitionProvider",
                importer,
                call,
            ),
        (found) => found.length > 0,
        "the definition of the shared module's export",
    );
    const target = definitions[0];
    const targetUri = target === undefined ? undefined : "targetUri" in target ? target.targetUri : target.uri;
    assert.equal(targetUri?.fsPath, vscode.Uri.file(shared).fsPath);

    const edited = "export const one = 'mine';\n";
    writeFileSync(shared, edited);
    await vscode.commands.executeCommand("mpp.push", vscode.Uri.file(root));
    const stored = await until(
        async () => (await client.sharedModules().list({ project: PROJECT, includeSource: true }))[0],
        (found) => found?.source === edited,
        "the edited shared module to be pushed",
    );
    assert.ok(stored);
    assert.deepEqual(stored.projects, [PROJECT]);
    assert.equal(stored.description, "helpers");
    assert.deepEqual(
        vscode.languages.getDiagnostics(vscode.Uri.file(shared)).filter((found) => found.source === "MPP"),
        [],
    );
}

async function checkResources(api: MppApi, client: MppClient): Promise<void> {
    const resources = client.project(PROJECT).resources();
    await resources.save({ name: "suite_flags", kind: "CONFIG", value: { beta: true } });
    await resources.save({ name: "suite_key", kind: "SECRET", value: "sk_suite" });
    await resources.save({ name: "suite_pool", kind: "SERVICE", source: SERVICE_SOURCE });
    const group: TreeNode = { type: "group", connection: CONNECTION, project: PROJECT, group: "resources" };
    assert.equal(api.tree.getTreeItem(group).contextValue, "group.resources");
    const nodes = await api.tree.getChildren(group);
    const byName = new Map(nodes.flatMap((node) => (node.type === "item" ? [[node.item.name, node] as const] : [])));
    const secret = byName.get("suite_key");
    const config = byName.get("suite_flags");
    const service = byName.get("suite_pool");
    assert.ok(secret !== undefined && config !== undefined && service !== undefined);
    const secretItem = api.tree.getTreeItem(secret);
    assert.equal((secretItem.iconPath as vscode.ThemeIcon).id, "lock");
    assert.equal(secretItem.contextValue, "item.resource.secret");
    assert.equal(secretItem.command, undefined);
    const serviceItem = api.tree.getTreeItem(service);
    assert.equal(serviceItem.description, "STOPPED");
    const source = await vscode.workspace.openTextDocument(serviceItem.command?.arguments?.[0] as vscode.Uri);
    assert.equal(source.getText(), SERVICE_SOURCE);
    assert.equal(source.languageId, "javascript");
    const configItem = api.tree.getTreeItem(config);
    const definition = await vscode.workspace.openTextDocument(configItem.command?.arguments?.[0] as vscode.Uri);
    assert.deepEqual(JSON.parse(definition.getText()), {
        name: "suite_flags",
        kind: "CONFIG",
        enabled: true,
        value: { beta: true },
    });
}

const GENERATED_TYPES = [
    "args",
    "mpp-args.d.ts",
    "mpp-buffer.d.ts",
    "mpp-crypto.d.ts",
    "mpp-events-util.d.ts",
    "mpp-fs.d.ts",
    "mpp-modules.d.ts",
    "mpp-resources.d.ts",
    "mpp-stream.d.ts",
    "mpp-test.d.ts",
    "mpp-url.d.ts",
    "mpp-values.d.ts",
    "resources",
];

suite("MPP extension", () => {
    let server: ServerProcess;
    let client: MppClient;
    let api: MppApi;
    let root: string;

    async function source(name: string): Promise<string | undefined> {
        return (await client.project(PROJECT).procedures().list({ includeSource: true })).find(
            (procedure) => procedure.name === name,
        )?.source;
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
        await project.procedures().save({ name: "hello", source: "return 'hello';" });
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
        assert.deepEqual(types.map(([name]) => name).sort(), GENERATED_TYPES);
        await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(root));
        const procedure = vscode.Uri.file(join(root, "procedures", "hello.js"));
        const pulled = await vscode.workspace.fs.readFile(procedure);
        assert.equal(Buffer.from(pulled).toString("utf8"), "return 'hello';");

        let treeRefreshes = 0;
        const listening = api.tree.onDidChangeTreeData(() => {
            treeRefreshes += 1;
        });
        await replaceText(procedure, "return 'hello from the editor';");
        await until(
            () => source("hello"),
            (text) => text === "return 'hello from the editor';",
            "the saved edit to reach the server",
        );
        await until(
            () => treeRefreshes,
            (count) => count > 0,
            "the Servers tree to refresh after the push",
        );
        listening.dispose();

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
        await checkMarkersClear(root, procedure);
    });

    test("a mirrored procedure is type-checked, and its top-level return is no error", () => checkTypeErrors(root));

    test("every mirror gets its own quick diff provider", async () => {
        const other = "suite_other";
        await client.project(other).create();
        await client.project(other).procedures().save({ name: "hello", source: "return 'other';" });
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
        assert.deepEqual(await childrenOf("typed"), ["item:schema", "documents", "indexes", "triggers"]);
        assert.deepEqual(await childrenOf("plain"), ["message:no schema", "documents", "indexes", "triggers"]);
        assert.deepEqual(await childrenOf("script_runs"), ["documents"]);
    });

    test("a shared module is listed and opens read-only, mirrors writable for an admin, completes, resolves and is pushed", () =>
        checkSharedModule(api, client, root));

    test("resources are listed with a lock on secrets, and configs and services open as documents", () =>
        checkResources(api, client));
});
