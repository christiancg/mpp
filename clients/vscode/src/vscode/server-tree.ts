import { ForbiddenError, type Document, type MppClient, type Project } from "mpp-client";
import * as vscode from "vscode";
import { RUN_HISTORY_COLLECTION } from "../core/catalogue.js";
import { companionOf, ItemKind, SCHEMA_NAME, type MirrorItem } from "../core/layout.js";
import { liveDescription, liveStreamsIn, type LiveStreams } from "../core/live-streams.js";
import { quotaDescription, quotasIn, quotaTooltip, type QuotaRow } from "../core/quotas.js";
import { resourceState, resourceSummary } from "../core/resources.js";
import { SOURCE_HIDDEN, sharedModuleSummary, sourceIsReadable } from "../core/shared-modules.js";
import { ConnectionStore } from "./connection-store.js";
import { remoteUri } from "./remote-documents.js";

export type TreeNode =
    | { readonly type: "connection"; readonly connection: string }
    | { readonly type: "project"; readonly connection: string; readonly project: string }
    | {
          readonly type: "group";
          readonly connection: string;
          readonly project: string;
          readonly group: Group;
          readonly liveStreams?: LiveStreams;
      }
    | {
          readonly type: "collection";
          readonly connection: string;
          readonly project: string;
          readonly collection: string;
      }
    | { readonly type: "triggers"; readonly connection: string; readonly project: string; readonly collection: string }
    | { readonly type: "documents"; readonly connection: string; readonly project: string; readonly collection: string }
    | { readonly type: "folder"; readonly connection: string; readonly project: string; readonly path: string }
    | {
          readonly type: "item";
          readonly connection: string;
          readonly project: string;
          readonly item: MirrorItem;
          readonly info: Document | undefined;
          readonly liveOpen?: number;
      }
    | { readonly type: "quota"; readonly connection: string; readonly project: string; readonly row: QuotaRow }
    | { readonly type: "more"; readonly parent: Extract<TreeNode, { type: "documents" }> }
    | { readonly type: "message"; readonly text: string; readonly icon: string };

type Group =
    | "collections"
    | "procedures"
    | "shared"
    | "resources"
    | "entrypoints"
    | "middlewares"
    | "mounts"
    | "schedules"
    | "files"
    | "quotas";

export const SHOW_HIDDEN_SOURCE = "mpp.showHiddenSource";

export function showHiddenSource(node: Extract<TreeNode, { type: "item" }>): void {
    void vscode.window.showInformationMessage(`${node.item.name}: ${SOURCE_HIDDEN}`);
}

const GROUPS: readonly { group: Group; label: string; icon: string }[] = [
    { group: "collections", label: "Collections", icon: "table" },
    { group: "procedures", label: "Procedures", icon: "symbol-function" },
    { group: "shared", label: "Shared modules", icon: "library" },
    { group: "resources", label: "Resources", icon: "key" },
    { group: "entrypoints", label: "Entrypoints", icon: "globe" },
    { group: "middlewares", label: "Middlewares", icon: "filter" },
    { group: "mounts", label: "Static mounts", icon: "file-symlink-directory" },
    { group: "schedules", label: "Schedules", icon: "watch" },
    { group: "files", label: "Files", icon: "files" },
    { group: "quotas", label: "Quotas", icon: "dashboard" },
];

const ICON_BY_KIND: Readonly<Record<ItemKind, string>> = {
    procedure: "symbol-function",
    sharedModule: "library",
    entrypoint: "globe",
    middleware: "filter",
    mount: "file-symlink-directory",
    schedule: "watch",
    resource: "symbol-constant",
    serviceSource: "server-process",
    trigger: "zap",
    schema: "symbol-structure",
    indexes: "list-ordered",
    file: "file",
    document: "json",
};

const ICON_BY_RESOURCE_KIND: Readonly<Record<string, string>> = {
    config: "settings",
    secret: "lock",
    service: "server-process",
};

const SERVER_OWNED = ["version", "definer", "updatedBy", "updatedAt", "createdAt", "url", "disabledReason"];

interface Listed {
    readonly name: string;
    readonly enabled?: boolean;
    readonly raw: Document;
}

export class ServerTree implements vscode.TreeDataProvider<TreeNode>, vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #changed = new vscode.EventEmitter<TreeNode | undefined>();
    readonly onDidChangeTreeData = this.#changed.event;
    readonly #loaded = new Map<string, number>();
    readonly #subscription: vscode.Disposable;

    constructor(connections: ConnectionStore) {
        this.#connections = connections;
        this.#subscription = connections.onDidChange(() => {
            this.refresh();
        });
    }

    refresh(node?: TreeNode): void {
        this.#changed.fire(node);
    }

    loadMore(node: Extract<TreeNode, { type: "documents" }>): void {
        const key = ServerTree.#documentsKey(node);
        this.#loaded.set(key, this.#pageSizeOf(key) + ServerTree.#pageSize());
        this.refresh(node);
    }

    getTreeItem(node: TreeNode): vscode.TreeItem {
        return treeItemOf(node);
    }

    async getChildren(node?: TreeNode): Promise<TreeNode[]> {
        if (node === undefined) {
            const problems = this.#connections
                .problems()
                .map((text) => ({ type: "message", text, icon: "warning" }) as const);
            const connections = this.#connections
                .profiles()
                .map((profile) => ({ type: "connection", connection: profile.name }) as const);
            return [...problems, ...connections];
        }
        if (node.type === "message" || node.type === "item" || node.type === "more" || node.type === "quota") {
            return [];
        }
        try {
            return await this.#connections.use(node.connection, (client) => this.#childrenOf(client, node));
        } catch (failure) {
            const text = failure instanceof ForbiddenError ? "not allowed" : (failure as Error).message;
            return [{ type: "message", text, icon: failure instanceof ForbiddenError ? "lock" : "error" }];
        }
    }

    dispose(): void {
        this.#subscription.dispose();
        this.#changed.dispose();
    }

    async #childrenOf(
        client: MppClient,
        node: Exclude<TreeNode, { type: "message" | "item" | "more" | "quota" }>,
    ): Promise<TreeNode[]> {
        const { connection } = node;
        switch (node.type) {
            case "connection":
                return (await client.listProjects()).map((project) => ({ type: "project", connection, project }));
            case "project": {
                const stats = await ServerTree.#stats(client, node.project);
                const liveStreams = stats === undefined ? undefined : liveStreamsIn(stats, node.project);
                const quotas = stats === undefined ? undefined : quotasIn(stats, node.project);
                return GROUPS.filter(({ group }) => group !== "quotas" || quotas !== undefined).map(({ group }) =>
                    group === "entrypoints" && liveStreams !== undefined
                        ? { type: "group", connection, project: node.project, group, liveStreams }
                        : { type: "group", connection, project: node.project, group },
                );
            }
            case "group":
                return this.#groupChildren(client, node);
            case "collection": {
                const documents: TreeNode = {
                    type: "documents",
                    connection,
                    project: node.project,
                    collection: node.collection,
                };
                if (node.collection === RUN_HISTORY_COLLECTION) {
                    return [documents];
                }
                return [
                    await ServerTree.#schemaNode(client, connection, node.project, node.collection),
                    { type: "triggers", connection, project: node.project, collection: node.collection },
                    documents,
                ];
            }
            case "triggers": {
                const triggers = await client.project(node.project).collection(node.collection).triggers().list();
                return ServerTree.#items(node, triggers, (name) => ({
                    kind: ItemKind.TRIGGER,
                    name,
                    collection: node.collection,
                }));
            }
            case "documents":
                return this.#documents(client.project(node.project), node);
            case "folder":
                return this.#folder(client.project(node.project), node);
        }
    }

    async #groupChildren(client: MppClient, node: Extract<TreeNode, { type: "group" }>): Promise<TreeNode[]> {
        const { connection } = node;
        const project = client.project(node.project);
        switch (node.group) {
            case "collections":
                return (await project.listCollections()).map((collection) => ({
                    type: "collection",
                    connection,
                    project: project.name,
                    collection,
                }));
            case "procedures":
                return ServerTree.#items(node, await project.procedures().list(false), (name) => ({
                    kind: ItemKind.PROCEDURE,
                    name,
                }));
            case "shared":
                return ServerTree.#items(node, await client.sharedModules.list({ project: project.name }), (name) => ({
                    kind: ItemKind.SHARED_MODULE,
                    name,
                }));
            case "resources":
                return ServerTree.#items(node, await project.resources().list(), (name) => ({
                    kind: ItemKind.RESOURCE,
                    name,
                }));
            case "entrypoints":
                return ServerTree.#entrypoints(node, await project.entrypoints().list());
            case "middlewares":
                return ServerTree.#items(node, await project.middlewares().list(), (name) => ({
                    kind: ItemKind.MIDDLEWARE,
                    name,
                }));
            case "mounts":
                return ServerTree.#items(node, await project.mounts().list(), (name) => ({
                    kind: ItemKind.MOUNT,
                    name,
                }));
            case "schedules":
                return ServerTree.#items(node, await project.schedules().list(), (name) => ({
                    kind: ItemKind.SCHEDULE,
                    name,
                }));
            case "files":
                return this.#folder(project, { type: "folder", connection, project: project.name, path: "/" });
            case "quotas":
                return (quotasIn(await project.stats(), project.name) ?? []).map((row) => ({
                    type: "quota",
                    connection,
                    project: project.name,
                    row,
                }));
        }
    }

    async #documents(project: Project, node: Extract<TreeNode, { type: "documents" }>): Promise<TreeNode[]> {
        const wanted = this.#pageSizeOf(ServerTree.#documentsKey(node));
        const rows = await project
            .collection(node.collection)
            .query()
            .sort("_id")
            .limit(wanted + 1)
            .toDocuments();
        const nodes: TreeNode[] = rows.slice(0, wanted).map((row) => ({
            type: "item",
            connection: node.connection,
            project: node.project,
            item: {
                kind: ItemKind.DOCUMENT,
                name: typeof row._id === "string" ? row._id : JSON.stringify(row._id),
                collection: node.collection,
            },
            info: row,
        }));
        return rows.length > wanted ? [...nodes, { type: "more", parent: node }] : nodes;
    }

    async #folder(project: Project, node: Extract<TreeNode, { type: "folder" }>): Promise<TreeNode[]> {
        const nodes: TreeNode[] = [];
        for await (const stat of project.files().list(node.path)) {
            nodes.push(
                stat.kind === "DIRECTORY"
                    ? { type: "folder", connection: node.connection, project: node.project, path: stat.path }
                    : {
                          type: "item",
                          connection: node.connection,
                          project: node.project,
                          item: { kind: ItemKind.FILE, name: stat.path },
                          info: { size: stat.size, version: stat.version, modifiedAt: stat.modifiedAt },
                      },
            );
        }
        return nodes;
    }

    #pageSizeOf(key: string): number {
        return this.#loaded.get(key) ?? ServerTree.#pageSize();
    }

    static async #schemaNode(
        client: MppClient,
        connection: string,
        project: string,
        collection: string,
    ): Promise<TreeNode> {
        try {
            if ((await client.project(project).collection(collection).schema().get()) === undefined) {
                return { type: "message", text: "no schema", icon: "circle-slash" };
            }
        } catch (failure) {
            return failure instanceof ForbiddenError
                ? { type: "message", text: "schema not allowed", icon: "lock" }
                : { type: "message", text: `schema: ${(failure as Error).message}`, icon: "error" };
        }
        const item = { kind: ItemKind.SCHEMA, name: SCHEMA_NAME, collection };
        return { type: "item", connection, project, item, info: undefined };
    }

    static async #stats(client: MppClient, project: string): Promise<Document | undefined> {
        try {
            return await client.project(project).stats();
        } catch {
            return undefined;
        }
    }

    static #entrypoints(node: Extract<TreeNode, { type: "group" }>, listed: readonly Listed[]): TreeNode[] {
        const live = node.liveStreams;
        return ServerTree.#items(node, listed, (name) => ({ kind: ItemKind.ENTRYPOINT, name })).map((child) =>
            child.type === "item" && live !== undefined && child.info?.live === true
                ? { ...child, liveOpen: live.byEntrypoint.get(child.item.name) ?? 0 }
                : child,
        );
    }

    static #pageSize(): number {
        return ConnectionStore.number("documentPageSize", 50);
    }

    static #documentsKey(node: Extract<TreeNode, { type: "documents" }>): string {
        return `${node.connection}/${node.project}/${node.collection}`;
    }

    static #items(
        parent: { readonly connection: string; readonly project: string },
        listed: readonly Listed[],
        itemFor: (name: string) => MirrorItem,
    ): TreeNode[] {
        return listed.map((entry) => ({
            type: "item",
            connection: parent.connection,
            project: parent.project,
            item: itemFor(entry.name),
            info: entry.raw,
        }));
    }
}

function hoverOf(kind: ItemKind, info: Document | undefined): vscode.MarkdownString | undefined {
    if (info === undefined) {
        return undefined;
    }
    if (kind === ItemKind.SHARED_MODULE) {
        return new vscode.MarkdownString(sharedModuleSummary(info).join("\n"));
    }
    if (kind === ItemKind.RESOURCE) {
        return new vscode.MarkdownString(resourceSummary(info).join("\n"));
    }
    const lines = SERVER_OWNED.concat(["size", "modifiedAt"])
        .filter((key) => info[key] !== undefined && info[key] !== null)
        .map((key) => `- **${key}**: ${JSON.stringify(info[key])}`);
    return lines.length === 0 ? undefined : new vscode.MarkdownString(lines.join("\n"));
}

function resourceTreeItem(node: Extract<TreeNode, { type: "item" }>, tree: vscode.TreeItem): vscode.TreeItem {
    const kind = typeof node.info?.kind === "string" ? node.info.kind : "";
    tree.iconPath = new vscode.ThemeIcon(ICON_BY_RESOURCE_KIND[kind] ?? ICON_BY_KIND[node.item.kind]);
    tree.contextValue = `item.resource.${kind}`;
    const state = node.info === undefined ? undefined : resourceState(node.info);
    if (state !== undefined) {
        tree.description = state;
    }
    if (kind === "secret") {
        return tree;
    }
    const opened = kind === "service" ? (companionOf(node.item) ?? node.item) : node.item;
    tree.command = {
        command: "vscode.open",
        title: "Open",
        arguments: [remoteUri(node.connection, node.project, opened)],
    };
    return tree;
}

function itemTreeItem(node: Extract<TreeNode, { type: "item" }>): vscode.TreeItem {
    const label =
        node.item.kind === ItemKind.FILE ? (node.item.name.split("/").pop() ?? node.item.name) : node.item.name;
    const tree = new vscode.TreeItem(label, vscode.TreeItemCollapsibleState.None);
    tree.iconPath = new vscode.ThemeIcon(ICON_BY_KIND[node.item.kind]);
    tree.contextValue = node.item.kind === ItemKind.SHARED_MODULE ? "sharedModule" : `item.${node.item.kind}`;
    tree.tooltip = hoverOf(node.item.kind, node.info);
    if (node.item.kind === ItemKind.RESOURCE) {
        return resourceTreeItem(node, tree);
    }
    const states = [
        ...(node.info?.live === true ? [liveDescription(node.liveOpen)] : []),
        ...(node.info?.enabled === false ? ["disabled"] : []),
    ];
    if (states.length > 0) {
        tree.description = states.join(", ");
    }
    if (node.liveOpen !== undefined) {
        tree.contextValue = `item.${node.item.kind}.live`;
    }
    if (node.item.kind === ItemKind.SHARED_MODULE && !sourceIsReadable(node.info)) {
        tree.command = { command: SHOW_HIDDEN_SOURCE, title: "Source hidden", arguments: [node] };
        return tree;
    }
    const uri = remoteUri(node.connection, node.project, node.item);
    tree.command = { command: "vscode.open", title: "Open", arguments: [uri] };
    return tree;
}

function groupContext(node: Extract<TreeNode, { type: "group" }>): string {
    if (node.group === "resources") {
        return "group.resources";
    }
    return node.liveStreams === undefined ? "group" : "group.entrypoints.live";
}

function quotaTreeItem(node: Extract<TreeNode, { type: "quota" }>): vscode.TreeItem {
    return Object.assign(new vscode.TreeItem(node.row.name, vscode.TreeItemCollapsibleState.None), {
        contextValue: node.row.overridden ? "quota.overridden" : "quota",
        description: quotaDescription(node.row),
        tooltip: new vscode.MarkdownString(quotaTooltip(node.row).join("\n")),
        iconPath: new vscode.ThemeIcon(node.row.overridden ? "pinned" : "dashboard"),
    });
}

function treeItemOf(node: TreeNode): vscode.TreeItem {
    const collapsed = vscode.TreeItemCollapsibleState.Collapsed;
    switch (node.type) {
        case "connection":
            return Object.assign(new vscode.TreeItem(node.connection, collapsed), {
                contextValue: "connection",
                iconPath: new vscode.ThemeIcon("server"),
            });
        case "project":
            return Object.assign(new vscode.TreeItem(node.project, collapsed), {
                contextValue: "project",
                iconPath: new vscode.ThemeIcon("project"),
            });
        case "group": {
            const group = GROUPS.find((candidate) => candidate.group === node.group);
            return Object.assign(new vscode.TreeItem(group?.label ?? node.group, collapsed), {
                contextValue: groupContext(node),
                iconPath: new vscode.ThemeIcon(group?.icon ?? "folder"),
            });
        }
        case "collection":
            return Object.assign(new vscode.TreeItem(node.collection, collapsed), {
                contextValue: "collection",
                iconPath: new vscode.ThemeIcon(node.collection === RUN_HISTORY_COLLECTION ? "history" : "table"),
            });
        case "triggers":
            return Object.assign(new vscode.TreeItem("Triggers", collapsed), { iconPath: new vscode.ThemeIcon("zap") });
        case "documents":
            return Object.assign(new vscode.TreeItem("Documents", collapsed), {
                iconPath: new vscode.ThemeIcon("json"),
            });
        case "folder":
            return Object.assign(new vscode.TreeItem(node.path.split("/").pop() ?? node.path, collapsed), {
                contextValue: "folder",
                iconPath: vscode.ThemeIcon.Folder,
            });
        case "item":
            return itemTreeItem(node);
        case "quota":
            return quotaTreeItem(node);
        case "more":
            return Object.assign(new vscode.TreeItem("Load more...", vscode.TreeItemCollapsibleState.None), {
                command: { command: "mpp.loadMore", title: "Load more", arguments: [node.parent] },
                iconPath: new vscode.ThemeIcon("ellipsis"),
            });
        case "message":
            return Object.assign(new vscode.TreeItem(node.text, vscode.TreeItemCollapsibleState.None), {
                iconPath: new vscode.ThemeIcon(node.icon),
            });
    }
}
