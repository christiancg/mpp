import * as vscode from "vscode";
import type { RunRow } from "./core/activity.js";
import { ActivityView, type ActivityNode, type DeadLetteredNode } from "./vscode/activity-view.js";
import { commandTitles } from "./core/command-titles.js";
import type { BrowseForm } from "./core/browser-messages.js";
import { DataTransfer, type DocumentsTarget } from "./vscode/data-transfer.js";
import { FileCommands, type FileTarget } from "./vscode/file-commands.js";
import { IndexCommands, type IndexTarget } from "./vscode/index-commands.js";
import { AdminCommands, type ConnectionTarget, type UserTarget } from "./vscode/admin-commands.js";
import { LENS_SELECTOR, MirrorLenses } from "./vscode/code-lenses.js";
import { ConnectionStore } from "./vscode/connection-store.js";
import { MppDebugging } from "./vscode/debug-adapter.js";
import { DocumentBrowser, type BrowserTarget } from "./vscode/document-browser.js";
import { ADD_LIST_VALUE, LIST_LENS_SELECTOR, ListLenses, REMOVE_LIST_VALUE } from "./vscode/list-lenses.js";
import { closeLiveStreams, type LiveStreamsTarget } from "./vscode/live-commands.js";
import { Feedback } from "./vscode/feedback.js";
import { type CreationTarget, MirrorCommands } from "./vscode/mirror-commands.js";
import { MirrorDirectories } from "./vscode/mirror-directories.js";
import { MirrorSchemas } from "./vscode/mirror-schemas.js";
import { ResourceChecks } from "./vscode/resource-checks.js";
import { ScriptTypes } from "./vscode/script-types.js";
import { Mirrors } from "./vscode/mirrors.js";
import { guarded, Output } from "./vscode/output.js";
import { newProject, type NewProjectTarget, type QuotaTarget, resetQuota, setQuota } from "./vscode/quota-commands.js";
import { PROCEDURE_LINK_SELECTOR, ProcedureLinks } from "./vscode/procedure-links.js";
import { PermissionDocuments } from "./vscode/permission-documents.js";
import { RemoteDocuments } from "./vscode/remote-documents.js";
import { setSecretValue, type SecretTarget } from "./vscode/resource-commands.js";
import { RunCommands } from "./vscode/run-commands.js";
import { MirrorScm } from "./vscode/scm.js";
import { ServerTree, SHOW_HIDDEN_SOURCE, showHiddenSource, type TreeNode } from "./vscode/server-tree.js";
import { StatsCommands, type StatsConnection, type StatsProject } from "./vscode/stats-commands.js";
import { pickCollection, pickProject } from "./vscode/targets.js";
import { TestExplorer, type TestingApi } from "./vscode/test-explorer.js";

type Handler = (...args: never[]) => Promise<void> | void;
type ProjectNode = Extract<TreeNode, { type: "project" }>;
type TransactionNode = Extract<ActivityNode, { type: "transaction" }>;

function refreshing<A>(tree: ServerTree, action: (argument: A) => Promise<boolean>): (argument: A) => Promise<void> {
    return async (argument) => {
        if (await action(argument)) {
            tree.refresh();
        }
    };
}

function scmRoot(argument: unknown): vscode.Uri | undefined {
    if (argument instanceof vscode.Uri) {
        return argument;
    }
    const root = (argument as { rootUri?: unknown } | undefined)?.rootUri;
    return root instanceof vscode.Uri ? root : undefined;
}

function statsCommands(connections: ConnectionStore, output: Output): Readonly<Record<string, Handler>> {
    const stats = new StatsCommands(connections, output);
    return {
        "mpp.showServerInfo": (node: StatsConnection | undefined) => stats.showServerInfo(node),
        "mpp.showProjectStats": (node: StatsProject | undefined) => stats.showProjectStats(node),
    };
}

function dataCommands(
    connections: ConnectionStore,
    mirrors: Mirrors,
    output: Output,
    tree: ServerTree,
): Readonly<Record<string, Handler>> {
    const indexes = new IndexCommands(connections, mirrors, output);
    const transfer = new DataTransfer(connections, output);
    return {
        "mpp.newIndex": refreshing(tree, async (node: IndexTarget | undefined) => {
            const target = node ?? (await pickCollection(connections));
            return target !== undefined && indexes.newIndex(target);
        }),
        "mpp.dropIndex": refreshing(tree, (node: Extract<TreeNode, { type: "index" }>) => indexes.dropIndex(node)),
        "mpp.importDocuments": refreshing(tree, async (node: DocumentsTarget | undefined) => {
            const target = node ?? (await pickCollection(connections));
            return target !== undefined && transfer.importDocuments(target);
        }),
        "mpp.exportDocuments": async (node: DocumentsTarget | undefined, form?: BrowseForm) => {
            const target = node ?? (await pickCollection(connections));
            if (target !== undefined) {
                await transfer.exportDocuments(target, form);
            }
        },
    };
}

export interface MppApi {
    readonly mirrors: Mirrors;
    readonly connections: ConnectionStore;
    readonly tree: ServerTree;
    readonly testing: TestingApi;
    readonly documents: DocumentBrowser;
    readonly activity: ActivityView;
    readonly schemas: MirrorSchemas;
    readonly directories: MirrorDirectories;
}

export async function activate(context: vscode.ExtensionContext): Promise<MppApi> {
    const output = new Output();
    const connections = new ConnectionStore(context.secrets);
    const remote = new RemoteDocuments(connections);
    const mirrors = new Mirrors(connections, context.asAbsolutePath("media"));
    const feedback = new Feedback(mirrors, output, remote);
    const tree = new ServerTree(connections);
    const activity = new ActivityView(connections, output);
    const mirrorCommands = new MirrorCommands(connections, mirrors, feedback, output);
    const run = new RunCommands(connections, mirrors, output, context.workspaceState);
    const scm = new MirrorScm(mirrors, output);
    const debugging = new MppDebugging(connections, mirrors, context.workspaceState);
    const testing = new TestExplorer(connections, mirrors, mirrorCommands);
    const documents = new DocumentBrowser(connections, context.workspaceState, context.extensionUri);
    const admin = new AdminCommands(connections, mirrors, output);
    const files = new FileCommands(connections, mirrors, mirrorCommands, output);
    const permissions = new PermissionDocuments(connections);
    const procedureLinks = new ProcedureLinks(connections, mirrors);
    const schemas = new MirrorSchemas(mirrors);
    const directories = new MirrorDirectories(mirrors);
    const lists = new ListLenses(connections, mirrors);
    context.subscriptions.push(output, connections, remote, mirrors, feedback, tree, activity, mirrorCommands, scm);
    const serversView = vscode.window.createTreeView("mppServers", { treeDataProvider: tree });
    context.subscriptions.push(testing, documents, permissions, schemas, new ScriptTypes(mirrors, output), serversView);
    context.subscriptions.push(
        directories,
        ...debugging.register(),
        vscode.window.registerTreeDataProvider("mppActivity", activity),
        vscode.languages.registerCodeLensProvider(LENS_SELECTOR, new MirrorLenses(mirrors)),
        vscode.languages.registerCodeLensProvider(LIST_LENS_SELECTOR, lists),
        vscode.languages.registerDocumentLinkProvider(PROCEDURE_LINK_SELECTOR, procedureLinks),
        vscode.languages.registerDefinitionProvider(PROCEDURE_LINK_SELECTOR, procedureLinks),
        ...ResourceChecks.register(connections, mirrors),
        vscode.workspace.onDidChangeWorkspaceFolders(() => void discover()),
        feedback.onDidChangeServer(() => {
            tree.refresh();
        }),
        vscode.window.onDidChangeActiveTextEditor((editor) => {
            feedback.idle(editor === undefined ? undefined : mirrors.mirrorOf(editor.document.uri));
        }),
    );

    const commands: Readonly<Record<string, Handler>> = {
        "mpp.addConnection": async () => {
            if ((await connections.add()) !== undefined) {
                tree.refresh();
            }
        },
        "mpp.editConnections": async () => {
            await vscode.commands.executeCommand("workbench.action.openSettings", "mpp.connections");
        },
        "mpp.forgetPassword": (node: Extract<TreeNode, { type: "connection" }>) =>
            connections.forgetPassword(node.connection),
        "mpp.refresh": async () => {
            await Promise.all(connections.profiles().map((profile) => connections.reset(profile.name)));
            tree.refresh();
            activity.refresh();
            remote.refreshAll();
            await scm.refresh();
        },
        "mpp.loadMore": (node: Extract<TreeNode, { type: "documents" }>) => {
            tree.loadMore(node);
        },
        "mpp.pullProject": async (node: Extract<TreeNode, { type: "project" }> | undefined) => {
            const target = node ?? (await pickProject(connections));
            if (target !== undefined) {
                await mirrorCommands.pullProject(target);
            }
        },
        "mpp.pull": (argument: unknown) => mirrorCommands.pull(scmRoot(argument)),
        "mpp.push": (argument: unknown) => mirrorCommands.push(scmRoot(argument)),
        "mpp.pushFile": (uri: vscode.Uri | undefined) => mirrorCommands.pushFile(uri),
        "mpp.compareWithServer": (uri: vscode.Uri | undefined) => mirrorCommands.compareWithServer(uri),
        "mpp.deleteOnServer": async (node: Extract<TreeNode, { type: "item" }>) => {
            await mirrorCommands.deleteOnServer(node);
            tree.refresh();
        },
        "mpp.setSecretValue": async (node: SecretTarget | undefined) => {
            if (await setSecretValue(connections, output, node)) {
                tree.refresh();
            }
        },
        "mpp.closeLiveStreams": refreshing(tree, (node: LiveStreamsTarget) =>
            closeLiveStreams(connections, output, node),
        ),
        "mpp.closeAllLiveStreams": refreshing(tree, (node: LiveStreamsTarget) =>
            closeLiveStreams(connections, output, node),
        ),
        "mpp.newProject": async (node: NewProjectTarget | undefined) => {
            if (await newProject(connections, output, node)) {
                tree.refresh();
            }
        },
        "mpp.setQuota": async (node: QuotaTarget) => {
            if (await setQuota(connections, output, node)) {
                tree.refresh();
            }
        },
        "mpp.resetQuota": async (node: QuotaTarget) => {
            if (await resetQuota(connections, output, node)) {
                tree.refresh();
            }
        },
        "mpp.newUser": refreshing(tree, (node: ConnectionTarget | undefined) => admin.newUser(node)),
        "mpp.deleteUser": refreshing(tree, (node: UserTarget) => admin.deleteUser(node)),
        "mpp.setUserPassword": async (node: UserTarget) => {
            await admin.setPassword(node);
        },
        "mpp.changeMyPassword": async (node: ConnectionTarget | undefined) => {
            await admin.changeMyPassword(node);
        },
        "mpp.editPermissions": (node: UserTarget) => admin.editPermissions(node),
        "mpp.setOwners": refreshing(tree, (node: ProjectNode | undefined) => admin.setOwners(node)),
        "mpp.dropProject": refreshing(tree, (node: ProjectNode | undefined) => admin.dropProject(node)),
        "mpp.dropCollection": refreshing(tree, (node: BrowserTarget | undefined) => admin.dropCollection(node)),
        "mpp.reindex": (node: BrowserTarget | undefined) => admin.reindex(node),
        "mpp.newSharedModule": async (node: CreationTarget | undefined) => {
            const mirror = await mirrorCommands.mirrorFor(node);
            if (mirror !== undefined) {
                await admin.newSharedModule(mirror);
            }
        },
        "mpp.newCollection": refreshing(tree, (node: CreationTarget | undefined) => admin.newCollection(node)),
        "mpp.newResource": refreshing(tree, (node: CreationTarget | undefined) => mirrorCommands.newResource(node)),
        "mpp.uploadFiles": refreshing(tree, (node: FileTarget | undefined) => files.uploadFiles(node)),
        "mpp.newDirectory": refreshing(tree, (node: FileTarget | undefined) => files.newDirectory(node)),
        "mpp.newFile": (node: FileTarget | undefined) => files.newFile(node),
        "mpp.moveFile": refreshing(tree, (node: unknown) => files.move(node ?? serversView.selection[0])),
        "mpp.newDocument": (node: CreationTarget | undefined) => mirrorCommands.newDocument(node),
        ...dataCommands(connections, mirrors, output, tree),
        "mpp.explainQuery": (argument: unknown) => run.explainQuery(argument),
        ...statsCommands(connections, output),
        "mpp.commitTransaction": (node: TransactionNode) => activity.resolveTransaction(node, true),
        "mpp.abortTransaction": (node: TransactionNode) => activity.resolveTransaction(node, false),
        "mpp.testTrigger": (argument: unknown) => run.testTrigger(argument),
        "mpp.newProcedure": (node: CreationTarget | undefined) => mirrorCommands.newItem("procedure", node),
        "mpp.newEntrypoint": (node: CreationTarget | undefined) => mirrorCommands.newItem("entrypoint", node),
        "mpp.newMiddleware": (node: CreationTarget | undefined) => mirrorCommands.newItem("middleware", node),
        "mpp.newStaticMount": (node: CreationTarget | undefined) => mirrorCommands.newItem("staticMount", node),
        "mpp.newSchedule": (node: CreationTarget | undefined) => mirrorCommands.newItem("schedule", node),
        "mpp.newTrigger": (node: CreationTarget | undefined) => mirrorCommands.newItem("trigger", node),
        "mpp.callProcedure": (argument: unknown) => run.callProcedure(argument),
        "mpp.sendRequest": (argument: unknown) => run.sendRequest(argument),
        "mpp.openStaticMount": (argument: unknown) => run.openStaticMount(argument),
        "mpp.runScript": (argument: unknown) => run.runScript(argument),
        "mpp.runQuery": (argument: unknown) => run.runQuery(argument),
        "mpp.browseDocuments": async (node: BrowserTarget | undefined) => {
            const target = node ?? (await pickCollection(connections));
            if (target !== undefined) {
                documents.open(target);
            }
        },
        "mpp.debugProcedure": (argument: unknown) => debugging.debugProcedure(argument),
        "mpp.attachDebugger": (node: Extract<TreeNode, { type: "project" }> | undefined) =>
            debugging.attachDebugger(node),
        "mpp.showOutput": () => {
            output.channel.show();
        },
        "mpp.editDocument": (node: Extract<TreeNode, { type: "item" }>) => mirrorCommands.editDocument(node),
        "mpp.goToProcedure": (node: Extract<TreeNode, { type: "item" }>) => procedureLinks.openFrom(node),
        [ADD_LIST_VALUE]: (uri: vscode.Uri, fieldId: string) => lists.addValue(uri, fieldId),
        [REMOVE_LIST_VALUE]: (uri: vscode.Uri, fieldId: string, value: string) =>
            lists.removeValue(uri, fieldId, value),
        "mpp.showProjectActivity": async (node: Extract<TreeNode, { type: "project" }> | undefined) => {
            const target = node ?? (await pickProject(connections));
            if (target !== undefined) {
                await activity.watch(target.connection, target.project);
            }
        },
        "mpp.showRun": (row: RunRow) => activity.showRun(row),
        [SHOW_HIDDEN_SOURCE]: (node: Extract<TreeNode, { type: "item" }>) => {
            showHiddenSource(node);
        },
        "mpp.cancelScriptRun": (node: Extract<ActivityNode, { type: "running" }>) => activity.cancel(node),
        "mpp.replayTriggerRun": (node: DeadLetteredNode) => activity.resolve(node, true),
        "mpp.discardTriggerRun": (node: DeadLetteredNode) => activity.resolve(node, false),
    };
    const titles = commandTitles(context.extension.packageJSON);
    for (const [id, handler] of Object.entries(commands)) {
        context.subscriptions.push(
            vscode.commands.registerCommand(id, (...args: never[]) =>
                guarded(output, titles.get(id) ?? id, async () => handler(...args)),
            ),
        );
    }

    async function discover(): Promise<void> {
        const problems = await mirrors.discover();
        problems.forEach((problem) => {
            output.fail("Reading a mirror", new Error(problem));
        });
        await directories.refresh();
        await scm.refresh();
    }

    await discover();
    await schemas.update();
    await testing.refresh();
    return { mirrors, connections, tree, testing, documents, activity, schemas, directories };
}

export function deactivate(): void {
    return undefined;
}
