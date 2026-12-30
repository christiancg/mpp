import { existsSync } from "node:fs";
import { join } from "node:path";
import * as vscode from "vscode";
import { ClientGateway } from "../core/catalogue.js";
import { encodeDocument } from "../core/codecs.js";
import { ResourceFileKind } from "../core/codecs.js";
import { resourceTemplates, type CreatableResourceKind } from "../core/creation.js";
import { FILES_FOLDER, isName, ItemKind, itemOf, kindLabel, pathOf, type MirrorItem } from "../core/layout.js";
import { writeLocal } from "../core/local.js";
import { contentVersion } from "../core/gateway.js";
import { deletionsOf } from "../core/indexes.js";
import { isResourceName } from "../core/resources.js";
import { templateFor } from "../core/templates.js";
import { ConnectionStore } from "./connection-store.js";
import type { Feedback } from "./feedback.js";
import type { Mirror, Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";
import { setSecretValue } from "./resource-commands.js";
import type { TreeNode } from "./server-tree.js";
import { uriArgument } from "./targets.js";

const DEBOUNCE_MS = 500;
const DELETE = "Delete on Server";
const PULL_FIRST = "Pull Project into Directory...";
const NO_MIRROR = "pull a project into a directory first (MPP: Pull Project into Directory...)";
const RESOURCE_KINDS = [ResourceFileKind.CONFIG, ResourceFileKind.SERVICE, ResourceFileKind.SECRET];

type NewKind = "procedure" | "entrypoint" | "middleware" | "staticMount" | "schedule" | "trigger";

export interface CreationTarget {
    readonly connection: string;
    readonly project: string;
    readonly collection?: string;
}

export class MirrorCommands implements vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #feedback: Feedback;
    readonly #output: Output;
    readonly #pending = new Map<
        string,
        { readonly mirror: Mirror; readonly path: string; readonly timer: NodeJS.Timeout }
    >();
    readonly #running = new Set<{ readonly mirror: Mirror; readonly done: Promise<void> }>();
    readonly #disposables: vscode.Disposable[] = [];

    constructor(connections: ConnectionStore, mirrors: Mirrors, feedback: Feedback, output: Output) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#feedback = feedback;
        this.#output = output;
        const watcher = vscode.workspace.createFileSystemWatcher(`**/${FILES_FOLDER}/**`);
        watcher.onDidChange((uri) => {
            this.schedulePush(uri);
        });
        watcher.onDidCreate((uri) => {
            this.schedulePush(uri);
        });
        this.#disposables.push(
            watcher,
            vscode.workspace.onDidSaveTextDocument((document) => {
                this.schedulePush(document.uri);
            }),
        );
    }

    async pullProject(node: { readonly connection: string; readonly project: string }): Promise<void> {
        const workspace = vscode.workspace.workspaceFolders?.[0]?.uri.fsPath;
        const suggested = workspace === undefined ? undefined : join(workspace, node.project);
        const picks = [
            ...(suggested === undefined ? [] : [{ label: `Into ${suggested}`, root: suggested }]),
            { label: "Choose a directory...", root: undefined },
        ];
        const choice = await vscode.window.showQuickPick(picks, { placeHolder: `Pull ${node.project} into` });
        if (choice === undefined) {
            return;
        }
        const root = choice.root ?? (await MirrorCommands.#chooseDirectory());
        if (root === undefined) {
            return;
        }
        const mirror = await this.#mirrors.create(root, node.connection, node.project);
        await this.pull(mirror);
        const uri = vscode.Uri.file(root);
        if (vscode.workspace.getWorkspaceFolder(uri) === undefined) {
            vscode.workspace.updateWorkspaceFolders(vscode.workspace.workspaceFolders?.length ?? 0, 0, { uri });
        }
    }

    async pull(target?: Mirror | vscode.Uri): Promise<void> {
        const mirror = target instanceof vscode.Uri || target === undefined ? await this.#mirrors.pick(target) : target;
        if (mirror === undefined) {
            return;
        }
        this.#feedback.busy(mirror, "pulling");
        this.#feedback.reportPull(mirror, await this.#mirrors.pull(mirror));
    }

    async push(argument?: vscode.Uri): Promise<void> {
        const mirror = await this.#mirrors.pick(argument);
        if (mirror === undefined) {
            return;
        }
        this.#feedback.busy(mirror, "checking");
        let plan = await this.#mirrors.planPush(mirror);
        if (plan.deletes.length > 0 || plan.indexDrops.length > 0) {
            const listed = deletionsOf(plan).join(", ");
            const choice = await vscode.window.showWarningMessage(
                `These were deleted locally. Delete them on ${mirror.state.project} too? ${listed}`,
                { modal: true },
                DELETE,
                "Keep on Server",
            );
            if (choice === undefined) {
                this.#feedback.idle(mirror);
                return;
            }
            if (choice !== DELETE) {
                plan = { ...plan, deletes: [], skippedDeletes: plan.deletes, indexDrops: [] };
            }
        }
        this.#feedback.busy(mirror, "pushing");
        this.#feedback.reportPush(mirror, await this.#mirrors.pushPlanned(mirror, plan));
        plan.conflicts.forEach((entry) => {
            void this.#feedback.resolveConflict(mirror, entry);
        });
    }

    async pushFile(argument?: vscode.Uri): Promise<void> {
        const uri = uriArgument(argument);
        const mirror = uri === undefined ? undefined : this.#mirrors.mirrorOf(uri);
        if (uri === undefined || mirror === undefined) {
            throw new Error("this file is not inside an MPP mirror");
        }
        await this.#pushPath(mirror, this.#mirrors.relativePath(mirror, uri));
    }

    async compareWithServer(argument?: vscode.Uri): Promise<void> {
        const uri = uriArgument(argument);
        const mirror = uri === undefined ? undefined : this.#mirrors.mirrorOf(uri);
        if (uri === undefined || mirror === undefined) {
            throw new Error("this file is not inside an MPP mirror");
        }
        await this.#feedback.compare(mirror, this.#mirrors.relativePath(mirror, uri));
    }

    async deleteOnServer(node: Extract<TreeNode, { type: "item" }>): Promise<void> {
        const choice = await vscode.window.showWarningMessage(
            `Delete ${pathOf(node.item)} on ${node.project}@${node.connection}?`,
            { modal: true },
            DELETE,
        );
        if (choice !== DELETE) {
            return;
        }
        await this.#connections.use(node.connection, (client) =>
            ClientGateway.of(client, node.project).remove(node.item),
        );
        this.#output.info(`deleted ${pathOf(node.item)} on ${node.project}@${node.connection}`);
    }

    async mirrorFor(target: CreationTarget | undefined): Promise<Mirror | undefined> {
        if (target === undefined) {
            const picked = await this.#mirrors.pick();
            if (picked === undefined) {
                throw new Error(NO_MIRROR);
            }
            return picked;
        }
        const existing = this.#mirrors.of(target.connection, target.project);
        if (existing !== undefined) {
            return existing;
        }
        const choice = await vscode.window.showWarningMessage(
            `${target.project} has no mirror. Pull it into a directory first, then create it there?`,
            { modal: true },
            PULL_FIRST,
        );
        if (choice !== PULL_FIRST) {
            return undefined;
        }
        await this.pullProject(target);
        return this.#mirrors.of(target.connection, target.project);
    }

    async newResource(node?: CreationTarget): Promise<boolean> {
        const kind = await vscode.window.showQuickPick(RESOURCE_KINDS, { placeHolder: "Which kind of resource?" });
        if (kind === undefined) {
            return false;
        }
        if (kind === ResourceFileKind.SECRET) {
            const target = node ?? (await this.mirrorFor(undefined))?.state;
            return target !== undefined && setSecretValue(this.#connections, this.#output, toResourcesGroup(target));
        }
        const mirror = await this.mirrorFor(node);
        const name =
            mirror === undefined
                ? undefined
                : await vscode.window.showInputBox({
                      prompt: `Name of the new ${kind.toLowerCase()}`,
                      validateInput: (value) =>
                          isResourceName(value) ? undefined : "3 to 64 letters, digits, _ and -",
                  });
        if (mirror === undefined || name === undefined) {
            return false;
        }
        const files = resourceTemplates(name, kind as CreatableResourceKind);
        await this.#refuseExisting(mirror, { kind: ItemKind.RESOURCE, name });
        await this.#writeNew(mirror, files);
        return false;
    }

    async newItem(kind: NewKind, node?: CreationTarget): Promise<void> {
        const mirror = await this.mirrorFor(node);
        if (mirror === undefined) {
            return;
        }
        const name = await vscode.window.showInputBox({
            prompt: `Name of the new ${kindLabel(kind)}`,
            validateInput: (value) => (isName(value) ? undefined : "letters, digits, _ and - only, at most 64"),
        });
        if (name === undefined) {
            return;
        }
        const collection =
            kind === ItemKind.TRIGGER
                ? (node?.collection ?? (await vscode.window.showInputBox({ prompt: "Collection" })))
                : undefined;
        if (kind === ItemKind.TRIGGER && (collection === undefined || !isName(collection))) {
            return;
        }
        const item: MirrorItem = collection === undefined ? { kind, name } : { kind, name, collection };
        await this.#refuseExisting(mirror, item);
        const procedureName =
            kind === ItemKind.PROCEDURE || kind === ItemKind.STATIC_MOUNT
                ? name
                : await this.#procedureFor(mirror, name);
        await this.#writeNew(mirror, [[item, templateFor(item, procedureName)]]);
    }

    async newDocument(node?: CreationTarget): Promise<void> {
        const mirror = await this.mirrorFor(node);
        if (mirror === undefined) {
            return;
        }
        const { connection, project } = mirror.state;
        const collection = node?.collection ?? (await this.#collectionOf(connection, project));
        const id =
            collection === undefined
                ? undefined
                : await vscode.window.showInputBox({
                      prompt: `_id of the new document in ${collection}`,
                      validateInput: (value) => (isName(value) ? undefined : "1 to 64 letters, digits, _ and -"),
                  });
        if (collection === undefined || id === undefined) {
            return;
        }
        const item: MirrorItem = { kind: ItemKind.DOCUMENT, name: id, collection };
        await this.#refuseExisting(mirror, item);
        const held = await this.#connections.use(connection, (client) =>
            client.project(project).collection(collection).findById(id),
        );
        if (held !== undefined) {
            await this.editDocument({ type: "item", connection, project, item, info: undefined });
            throw new Error(`${id} already exists in ${collection}, so it was opened instead`);
        }
        await this.#writeNew(mirror, [[item, encodeDocument({ _id: id })]]);
    }

    async #collectionOf(connection: string, project: string): Promise<string | undefined> {
        const names = await this.#connections.use(connection, (client) => client.project(project).listCollections());
        return vscode.window.showQuickPick(names, { placeHolder: `Which collection of ${project}?` });
    }

    async #refuseExisting(mirror: Mirror, item: MirrorItem): Promise<void> {
        const uri = this.#mirrors.uriOf(mirror, pathOf(item));
        if (existsSync(uri.fsPath)) {
            await vscode.window.showTextDocument(uri);
            throw new Error(`${pathOf(item)} already exists, so it was opened instead`);
        }
    }

    async #writeNew(mirror: Mirror, files: readonly (readonly [MirrorItem, string])[]): Promise<void> {
        const [first] = files;
        if (first === undefined) {
            return;
        }
        for (const [item, content] of files) {
            await writeLocal(mirror.root, pathOf(item), Buffer.from(content));
        }
        const opened = files[files.length - 1] ?? first;
        await vscode.window.showTextDocument(this.#mirrors.uriOf(mirror, pathOf(opened[0])));
    }

    async editDocument(node: Extract<TreeNode, { type: "item" }>): Promise<void> {
        const mirror = this.#mirrors.of(node.connection, node.project);
        if (mirror === undefined) {
            throw new Error(`pull ${node.project} into a directory first, then edit its documents there`);
        }
        const found = await this.#connections.use(node.connection, (client) =>
            client
                .project(node.project)
                .collection(node.item.collection ?? "")
                .findById(node.item.name),
        );
        if (found === undefined) {
            throw new Error(`${node.item.name} no longer exists`);
        }
        const path = pathOf(node.item);
        const content = Buffer.from(encodeDocument(found));
        await this.#mirrors.track(mirror, path, content, contentVersion(content));
        await vscode.window.showTextDocument(this.#mirrors.uriOf(mirror, path));
    }

    dispose(): void {
        this.#pending.forEach((pending) => {
            clearTimeout(pending.timer);
        });
        this.#disposables.forEach((disposable) => {
            disposable.dispose();
        });
    }

    async #procedureFor(mirror: Mirror, fallback: string): Promise<string> {
        const local = Object.keys(mirror.state.items)
            .map((path) => itemOf(path))
            .filter((item) => item?.kind === ItemKind.PROCEDURE)
            .map((item) => item?.name ?? "");
        const picked = await vscode.window.showQuickPick([...local, `(new) ${fallback}`], {
            placeHolder: "Which procedure runs it?",
        });
        return picked === undefined || picked.startsWith("(new) ") ? fallback : picked;
    }

    schedulePush(uri: vscode.Uri): void {
        const mirror = this.#mirrors.mirrorOf(uri);
        if (mirror === undefined || !ConnectionStore.flag("pushOnSave", true)) {
            return;
        }
        const path = this.#mirrors.relativePath(mirror, uri);
        if (itemOf(path) === undefined) {
            return;
        }
        clearTimeout(this.#pending.get(uri.fsPath)?.timer);
        const timer = setTimeout(() => {
            this.#pending.delete(uri.fsPath);
            void this.#startPush(mirror, path);
        }, DEBOUNCE_MS);
        this.#pending.set(uri.fsPath, { mirror, path, timer });
    }

    async flush(mirror: Mirror): Promise<void> {
        for (const [key, pending] of this.#pending) {
            if (pending.mirror.root === mirror.root) {
                clearTimeout(pending.timer);
                this.#pending.delete(key);
                void this.#startPush(pending.mirror, pending.path);
            }
        }
        const running = [...this.#running].filter((push) => push.mirror.root === mirror.root);
        await Promise.all(running.map((push) => push.done));
    }

    #startPush(mirror: Mirror, path: string): Promise<void> {
        const done = this.#pushIfChanged(mirror, path).catch((failure: unknown) => {
            this.#output.fail(`Pushing ${path}`, failure);
            this.#feedback.idle(mirror);
        });
        const push = { mirror, done };
        this.#running.add(push);
        void done.then(() => this.#running.delete(push));
        return done;
    }

    async #pushIfChanged(mirror: Mirror, path: string): Promise<void> {
        if (await this.#mirrors.isSynced(mirror, path)) {
            this.#feedback.clearMarkers(mirror, path);
        } else {
            await this.#pushPath(mirror, path);
        }
    }

    async #pushPath(mirror: Mirror, path: string): Promise<void> {
        this.#feedback.busy(mirror, `pushing ${path}`);
        const report = await this.#mirrors.pushPath(mirror, path);
        this.#feedback.reportPush(mirror, report, path);
        report.plan.conflicts.forEach((entry) => {
            void this.#feedback.resolveConflict(mirror, entry);
        });
    }

    static async #chooseDirectory(): Promise<string | undefined> {
        const chosen = await vscode.window.showOpenDialog({
            canSelectFolders: true,
            canSelectFiles: false,
            openLabel: "Pull Here",
        });
        return chosen?.[0]?.fsPath;
    }
}

function toResourcesGroup(target: {
    readonly connection: string;
    readonly project: string;
}): Extract<TreeNode, { type: "group" }> {
    return { type: "group", connection: target.connection, project: target.project, group: "resources" };
}
