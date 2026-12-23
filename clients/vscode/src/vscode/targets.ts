import * as vscode from "vscode";
import { itemOf, type MirrorItem } from "../core/layout.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirror, Mirrors } from "./mirrors.js";
import type { TreeNode } from "./server-tree.js";

export interface Target {
    readonly connection: string;
    readonly project: string;
    readonly item: MirrorItem | undefined;
    readonly mirror: Mirror | undefined;
    readonly uri: vscode.Uri | undefined;
}

function isTreeNode(value: unknown): value is TreeNode {
    return typeof value === "object" && value !== null && "type" in value && "connection" in value;
}

export function uriArgument(argument: unknown): vscode.Uri | undefined {
    return argument instanceof vscode.Uri ? argument : vscode.window.activeTextEditor?.document.uri;
}

export async function pickConnection(connections: ConnectionStore): Promise<string | undefined> {
    return vscode.window.showQuickPick(
        connections.profiles().map((profile) => profile.name),
        { placeHolder: "Which connection?" },
    );
}

export async function pickProject(
    connections: ConnectionStore,
): Promise<{ connection: string; project: string } | undefined> {
    const connection = await pickConnection(connections);
    if (connection === undefined) {
        return undefined;
    }
    const projects = await connections.use(connection, (client) => client.listProjects());
    const project = await vscode.window.showQuickPick(projects, { placeHolder: "Which project?" });
    return project === undefined ? undefined : { connection, project };
}

export async function pickCollection(
    connections: ConnectionStore,
): Promise<{ connection: string; project: string; collection: string } | undefined> {
    const picked = await pickProject(connections);
    if (picked === undefined) {
        return undefined;
    }
    const collections = await connections.use(picked.connection, (client) =>
        client.project(picked.project).listCollections(),
    );
    const collection = await vscode.window.showQuickPick(collections, { placeHolder: "Which collection?" });
    return collection === undefined ? undefined : { ...picked, collection };
}

export async function targetOf(
    argument: unknown,
    mirrors: Mirrors,
    connections: ConnectionStore,
): Promise<Target | undefined> {
    if (isTreeNode(argument) && "project" in argument) {
        const item = argument.type === "item" ? argument.item : undefined;
        return { connection: argument.connection, project: argument.project, item, mirror: undefined, uri: undefined };
    }
    const uri = uriArgument(argument);
    const mirror = uri === undefined ? undefined : mirrors.mirrorOf(uri);
    if (uri !== undefined && mirror !== undefined) {
        const item = itemOf(mirrors.relativePath(mirror, uri));
        return { connection: mirror.state.connection, project: mirror.state.project, item, mirror, uri };
    }
    const picked = await pickProject(connections);
    return picked === undefined ? undefined : { ...picked, item: undefined, mirror: undefined, uri };
}

export async function textOfTarget(target: Target, read: () => Promise<Uint8Array | undefined>): Promise<string> {
    if (target.uri !== undefined && target.mirror !== undefined) {
        const open = vscode.workspace.textDocuments.find(
            (document) => document.uri.toString() === target.uri?.toString(),
        );
        if (open !== undefined) {
            return open.getText();
        }
        return Buffer.from(await vscode.workspace.fs.readFile(target.uri)).toString("utf8");
    }
    const content = await read();
    if (content === undefined) {
        throw new Error("the item no longer exists on the server");
    }
    return Buffer.from(content).toString("utf8");
}
