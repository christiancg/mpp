import * as vscode from "vscode";
import { isResourceName, secretSave } from "../core/resources.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Output } from "./output.js";
import type { TreeNode } from "./server-tree.js";
import { pickProject } from "./targets.js";

export type SecretTarget = Extract<TreeNode, { type: "item" }> | Extract<TreeNode, { type: "group" }>;

function askName(): Thenable<string | undefined> {
    return vscode.window.showInputBox({
        prompt: "Name of the new secret",
        validateInput: (value) => (isResourceName(value) ? undefined : "3 to 64 letters, digits, _ and -"),
    });
}

function askValue(name: string): Thenable<string | undefined> {
    return vscode.window.showInputBox({
        prompt: `Value of ${name}: it is sealed on the server, never shown again and never written to the mirror`,
        password: true,
        ignoreFocusOut: true,
        validateInput: (value) => (value.length > 0 ? undefined : "the value cannot be empty"),
    });
}

export async function setSecretValue(
    connections: ConnectionStore,
    output: Output,
    node: SecretTarget | undefined,
): Promise<boolean> {
    const target = node ?? (await pickProject(connections));
    if (target === undefined) {
        return false;
    }
    const existing = node?.type === "item" ? node : undefined;
    const name = existing?.item.name ?? (await askName());
    if (name === undefined) {
        return false;
    }
    const value = await askValue(name);
    if (value === undefined) {
        return false;
    }
    await connections.use(target.connection, (client) =>
        client
            .project(target.project)
            .resources()
            .save(secretSave(name, value, existing?.info)),
    );
    output.info(`set the value of the secret ${name} on ${target.project}@${target.connection}`);
    return true;
}
