import * as vscode from "vscode";
import { closedMessage } from "../core/live-streams.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Output } from "./output.js";
import type { TreeNode } from "./server-tree.js";

export type LiveStreamsTarget = Extract<TreeNode, { type: "item" }> | Extract<TreeNode, { type: "group" }>;

const CLOSE = "Close";

function scopeOf(node: LiveStreamsTarget): string | undefined {
    return node.type === "item" ? node.item.name : undefined;
}

function questionOf(node: LiveStreamsTarget): string {
    const entrypoint = scopeOf(node);
    const streams = entrypoint === undefined ? "every live stream" : `the live streams of ${entrypoint}`;
    return `Close ${streams} on ${node.project}@${node.connection}? Their clients get an end event.`;
}

export async function closeLiveStreams(
    connections: ConnectionStore,
    output: Output,
    node: LiveStreamsTarget,
): Promise<boolean> {
    const choice = await vscode.window.showWarningMessage(questionOf(node), { modal: true }, CLOSE);
    if (choice !== CLOSE) {
        return false;
    }
    const entrypoint = scopeOf(node);
    const closed = await connections.use(node.connection, (client) =>
        client.project(node.project).entrypoints().closeLiveStreams(entrypoint),
    );
    const message = closedMessage(closed);
    output.info(`${message} (${entrypoint ?? "every entrypoint"} on ${node.project}@${node.connection})`);
    void vscode.window.showInformationMessage(message);
    return true;
}
