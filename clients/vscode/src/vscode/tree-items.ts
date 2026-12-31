import type { Document } from "mpp-client";
import * as vscode from "vscode";
import { SCRIPT_RUNS_COLLECTION } from "../core/catalogue.js";
import { indexKindOf } from "../core/creation.js";
import { companionOf, ItemKind } from "../core/layout.js";
import { liveDescription } from "../core/live-streams.js";
import { quotaDescription, quotaTooltip } from "../core/quotas.js";
import { resourceState, resourceSummary } from "../core/resources.js";
import { SOURCE_HIDDEN, sharedModuleSummary, sourceIsReadable } from "../core/shared-modules.js";
import { remoteUri } from "./remote-documents.js";
import type { Group, TreeNode } from "./server-tree.js";

export const SHOW_HIDDEN_SOURCE = "mpp.showHiddenSource";

export function showHiddenSource(node: Extract<TreeNode, { type: "item" }>): void {
    void vscode.window.showInformationMessage(`${node.item.name}: ${SOURCE_HIDDEN}`);
}

export const GROUPS: readonly { group: Group; label: string; icon: string }[] = [
    { group: "collections", label: "Collections", icon: "table" },
    { group: "procedures", label: "Procedures", icon: "symbol-function" },
    { group: "sharedModules", label: "Shared modules", icon: "library" },
    { group: "resources", label: "Resources", icon: "key" },
    { group: "entrypoints", label: "Entrypoints", icon: "globe" },
    { group: "middlewares", label: "Middlewares", icon: "filter" },
    { group: "staticMounts", label: "Static mounts", icon: "file-symlink-directory" },
    { group: "schedules", label: "Schedules", icon: "watch" },
    { group: "files", label: "Files", icon: "files" },
    { group: "quotas", label: "Quotas", icon: "dashboard" },
];

const ICON_BY_KIND: Readonly<Record<ItemKind, string>> = {
    procedure: "symbol-function",
    sharedModule: "library",
    entrypoint: "globe",
    middleware: "filter",
    staticMount: "file-symlink-directory",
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
    CONFIG: "settings",
    SECRET: "lock",
    SERVICE: "server-process",
};

const SERVER_OWNED = ["version", "definer", "updatedBy", "updatedAt", "createdAt", "url", "disabledReason"];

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
    const lines = SERVER_OWNED.concat(["sizeBytes"])
        .filter((key) => info[key] !== undefined && info[key] !== null)
        .map((key) => `- **${key}**: ${JSON.stringify(info[key])}`);
    return lines.length === 0 ? undefined : new vscode.MarkdownString(lines.join("\n"));
}

function resourceTreeItem(node: Extract<TreeNode, { type: "item" }>, tree: vscode.TreeItem): vscode.TreeItem {
    const kind = typeof node.info?.kind === "string" ? node.info.kind : "";
    tree.iconPath = new vscode.ThemeIcon(ICON_BY_RESOURCE_KIND[kind] ?? ICON_BY_KIND[node.item.kind]);
    tree.contextValue = `item.resource.${kind.toLowerCase()}`;
    const state = node.info === undefined ? undefined : resourceState(node.info);
    if (state !== undefined) {
        tree.description = state;
    }
    if (kind === "SECRET") {
        return tree;
    }
    const opened = kind === "SERVICE" ? (companionOf(node.item) ?? node.item) : node.item;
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
    return node.liveStreams === undefined ? `group.${node.group}` : "group.entrypoints.live";
}

function indexTreeItem(node: Extract<TreeNode, { type: "index" }>): vscode.TreeItem {
    const kind = indexKindOf(node.index);
    const icon = node.index.text ? "whole-word" : node.index.unique ? "lock" : "symbol-key";
    return Object.assign(new vscode.TreeItem(node.index.field, vscode.TreeItemCollapsibleState.None), {
        contextValue: "index",
        description: kind === "index" ? undefined : kind,
        tooltip: `${kind} on ${node.collection}`,
        iconPath: new vscode.ThemeIcon(icon),
    });
}

function quotaTreeItem(node: Extract<TreeNode, { type: "quota" }>): vscode.TreeItem {
    return Object.assign(new vscode.TreeItem(node.row.name, vscode.TreeItemCollapsibleState.None), {
        contextValue: node.row.overridden ? "quota.overridden" : "quota",
        description: quotaDescription(node.row),
        tooltip: new vscode.MarkdownString(quotaTooltip(node.row).join("\n")),
        iconPath: new vscode.ThemeIcon(node.row.overridden ? "pinned" : "dashboard"),
    });
}

function userTreeItem(node: Extract<TreeNode, { type: "user" }>): vscode.TreeItem {
    const owns = node.owned.length === 0 ? [] : [`owns ${node.owned.join(", ")}`];
    const description = [...(node.admin ? ["admin"] : []), ...owns].join(", ");
    return Object.assign(new vscode.TreeItem(node.username, vscode.TreeItemCollapsibleState.None), {
        contextValue: "user",
        description,
        iconPath: new vscode.ThemeIcon(node.admin ? "shield" : "person"),
        command: { command: "mpp.editPermissions", title: "Edit Permissions", arguments: [node] },
    });
}

export function treeItemOf(node: TreeNode): vscode.TreeItem {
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
                iconPath: new vscode.ThemeIcon(node.collection === SCRIPT_RUNS_COLLECTION ? "history" : "table"),
            });
        case "triggers":
            return Object.assign(new vscode.TreeItem("Triggers", collapsed), {
                contextValue: "triggers",
                iconPath: new vscode.ThemeIcon("zap"),
            });
        case "documents":
            return Object.assign(new vscode.TreeItem("Documents", collapsed), {
                contextValue: "documents",
                iconPath: new vscode.ThemeIcon("json"),
            });
        case "indexes":
            return Object.assign(new vscode.TreeItem("Indexes", collapsed), {
                contextValue: "indexes",
                iconPath: new vscode.ThemeIcon("list-tree"),
            });
        case "index":
            return indexTreeItem(node);
        case "directory":
            return Object.assign(new vscode.TreeItem(node.path.split("/").pop() ?? node.path, collapsed), {
                contextValue: "directory",
                iconPath: vscode.ThemeIcon.Folder,
            });
        case "item":
            return itemTreeItem(node);
        case "quota":
            return quotaTreeItem(node);
        case "users":
            return Object.assign(new vscode.TreeItem("Users", collapsed), {
                contextValue: "users",
                iconPath: new vscode.ThemeIcon("organization"),
            });
        case "user":
            return userTreeItem(node);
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
