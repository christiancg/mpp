import { ForbiddenError, type Document, type MppClient, type Project } from "mpp-client";
import * as vscode from "vscode";
import { SCRIPT_RUNS_COLLECTION } from "../core/catalogue.js";
import type { IndexSpec } from "../core/codecs.js";
import { indexesIn } from "../core/indexes.js";
import { ItemKind, SCHEMA_NAME, type MirrorItem } from "../core/layout.js";
import { liveStreamsIn, type LiveStreams } from "../core/live-streams.js";
import { isAdmin } from "../core/permissions.js";
import { quotasIn, type QuotaRow } from "../core/quotas.js";
import { serverInfoLines } from "../core/server-info.js";
import { ConnectionStore } from "./connection-store.js";
import { GROUPS, treeItemOf } from "./tree-items.js";

export { SHOW_HIDDEN_SOURCE, showHiddenSource } from "./tree-items.js";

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
    | { readonly type: "indexes"; readonly connection: string; readonly project: string; readonly collection: string }
    | {
          readonly type: "index";
          readonly connection: string;
          readonly project: string;
          readonly collection: string;
          readonly index: IndexSpec;
      }
    | { readonly type: "directory"; readonly connection: string; readonly project: string; readonly path: string }
    | {
          readonly type: "item";
          readonly connection: string;
          readonly project: string;
          readonly item: MirrorItem;
          readonly info: Document | undefined;
          readonly liveOpen?: number;
      }
    | { readonly type: "quota"; readonly connection: string; readonly project: string; readonly row: QuotaRow }
    | { readonly type: "users"; readonly connection: string }
    | {
          readonly type: "user";
          readonly connection: string;
          readonly username: string;
          readonly admin: boolean;
          readonly owned: readonly string[];
      }
    | { readonly type: "more"; readonly parent: Extract<TreeNode, { type: "documents" }> }
    | { readonly type: "message"; readonly text: string; readonly icon: string };

export type Group =
    | "collections"
    | "procedures"
    | "sharedModules"
    | "resources"
    | "entrypoints"
    | "middlewares"
    | "staticMounts"
    | "schedules"
    | "files"
    | "quotas";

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
    readonly #versions = new Map<string, string>();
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
        const item = treeItemOf(node);
        const version = node.type === "connection" ? this.#versions.get(node.connection) : undefined;
        if (version !== undefined) {
            item.description = version;
        }
        return item;
    }

    async resolveTreeItem(item: vscode.TreeItem, node: TreeNode): Promise<vscode.TreeItem> {
        if (node.type !== "connection") {
            return item;
        }
        try {
            const info = await this.#connections.serverInfo(node.connection);
            this.#remember(node, info.version);
            item.tooltip = new vscode.MarkdownString(serverInfoLines(info.raw).join("  \n"));
        } catch (failure) {
            item.tooltip = `${node.connection}: ${(failure as Error).message}`;
        }
        return item;
    }

    #remember(node: Extract<TreeNode, { type: "connection" }>, version: string | undefined): void {
        if (version !== undefined && this.#versions.get(node.connection) !== version) {
            this.#versions.set(node.connection, version);
            this.refresh(node);
        }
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
        if (
            node.type === "message" ||
            node.type === "item" ||
            node.type === "more" ||
            node.type === "quota" ||
            node.type === "user" ||
            node.type === "index"
        ) {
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
        node: Exclude<TreeNode, { type: "message" | "item" | "more" | "quota" | "user" | "index" }>,
    ): Promise<TreeNode[]> {
        const { connection } = node;
        switch (node.type) {
            case "connection": {
                this.#remember(node, (await client.serverInfo()).version);
                const projects = (await client.listProjects()).map(
                    (project) => ({ type: "project", connection, project }) as const,
                );
                return (await isAdmin(client)) ? [...projects, { type: "users", connection }] : projects;
            }
            case "users":
                return (await client.admin().users().list()).map((user) => ({
                    type: "user",
                    connection,
                    username: user.username,
                    admin: user.admin,
                    owned: user.ownedProjects,
                }));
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
                if (node.collection === SCRIPT_RUNS_COLLECTION) {
                    return [documents];
                }
                return [
                    await ServerTree.#schemaNode(client, connection, node.project, node.collection),
                    documents,
                    { type: "indexes", connection, project: node.project, collection: node.collection },
                    { type: "triggers", connection, project: node.project, collection: node.collection },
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
            case "indexes": {
                const indexes = indexesIn(await client.project(node.project).stats(), node.project).get(
                    node.collection,
                );
                return (indexes ?? []).map((index) => ({ ...node, type: "index", index }));
            }
            case "directory":
                return this.#directory(client.project(node.project), node);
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
                return ServerTree.#items(node, await project.procedures().list(), (name) => ({
                    kind: ItemKind.PROCEDURE,
                    name,
                }));
            case "sharedModules":
                return ServerTree.#items(
                    node,
                    await client.sharedModules().list({ project: project.name }),
                    (name) => ({
                        kind: ItemKind.SHARED_MODULE,
                        name,
                    }),
                );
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
            case "staticMounts":
                return ServerTree.#items(node, await project.staticMounts().list(), (name) => ({
                    kind: ItemKind.STATIC_MOUNT,
                    name,
                }));
            case "schedules":
                return ServerTree.#items(node, await project.schedules().list(), (name) => ({
                    kind: ItemKind.SCHEDULE,
                    name,
                }));
            case "files":
                return this.#directory(project, { type: "directory", connection, project: project.name, path: "/" });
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

    async #directory(project: Project, node: Extract<TreeNode, { type: "directory" }>): Promise<TreeNode[]> {
        const nodes: TreeNode[] = [];
        for await (const stat of project.files().list(node.path)) {
            nodes.push(
                stat.kind === "DIRECTORY"
                    ? { type: "directory", connection: node.connection, project: node.project, path: stat.path }
                    : {
                          type: "item",
                          connection: node.connection,
                          project: node.project,
                          item: { kind: ItemKind.FILE, name: stat.path },
                          info: { sizeBytes: stat.sizeBytes, version: stat.version, updatedAt: stat.updatedAt },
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
