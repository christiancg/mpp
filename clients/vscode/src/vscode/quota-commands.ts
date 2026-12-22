import type { ProjectQuotas } from "mpp-client";
import * as vscode from "vscode";
import {
    editableAmount,
    isProjectName,
    parseQuotaValue,
    QUOTA_NAMES,
    quotaHint,
    type QuotaName,
} from "../core/quotas.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Output } from "./output.js";
import type { TreeNode } from "./server-tree.js";

export type QuotaTarget = Extract<TreeNode, { type: "quota" }>;
export type NewProjectTarget = Extract<TreeNode, { type: "connection" }>;

const SERVER_DEFAULTS = "Use the server defaults";
const SET_QUOTAS = "Set quotas now...";

function problemOf(name: QuotaName, text: string): string | undefined {
    const parsed = parseQuotaValue(name, text);
    return "problem" in parsed ? parsed.problem : undefined;
}

async function askAmount(name: QuotaName, project: string, current = ""): Promise<number | undefined> {
    const text = await vscode.window.showInputBox({
        title: `${name} quota of ${project}`,
        prompt: `New limit: ${quotaHint(name)}. An owner can go up to the server default, an admin above it.`,
        value: current,
        ignoreFocusOut: true,
        validateInput: (value) => problemOf(name, value),
    });
    if (text === undefined) {
        return undefined;
    }
    const parsed = parseQuotaValue(name, text);
    return "value" in parsed ? parsed.value : undefined;
}

export async function setQuota(connections: ConnectionStore, output: Output, node: QuotaTarget): Promise<boolean> {
    const value = await askAmount(node.row.name, node.project, editableAmount(node.row));
    if (value === undefined) {
        return false;
    }
    await connections.use(node.connection, (client) =>
        client.project(node.project).setQuotas({ [node.row.name]: value }),
    );
    output.info(`set the ${node.row.name} quota of ${node.project}@${node.connection} to ${String(value)}`);
    return true;
}

export async function resetQuota(connections: ConnectionStore, output: Output, node: QuotaTarget): Promise<boolean> {
    await connections.use(node.connection, (client) =>
        client.project(node.project).setQuotas({ [node.row.name]: null }),
    );
    output.info(`put the ${node.row.name} quota of ${node.project}@${node.connection} back to the server default`);
    return true;
}

async function pickConnection(connections: ConnectionStore): Promise<string | undefined> {
    return vscode.window.showQuickPick(
        connections.profiles().map((profile) => profile.name),
        { placeHolder: "Which connection?" },
    );
}

async function askQuotas(project: string): Promise<ProjectQuotas | undefined> {
    const how = await vscode.window.showQuickPick([SERVER_DEFAULTS, SET_QUOTAS], {
        placeHolder: `Quotas of ${project}`,
    });
    if (how !== SET_QUOTAS) {
        return how === SERVER_DEFAULTS ? {} : undefined;
    }
    const names = await vscode.window.showQuickPick([...QUOTA_NAMES], {
        placeHolder: "Which quotas? The others follow the server defaults",
        canPickMany: true,
    });
    if (names === undefined) {
        return undefined;
    }
    const quotas: Partial<Record<QuotaName, number>> = {};
    for (const name of QUOTA_NAMES.filter((candidate) => names.includes(candidate))) {
        const value = await askAmount(name, project);
        if (value === undefined) {
            return undefined;
        }
        quotas[name] = value;
    }
    return quotas;
}

export async function newProject(
    connections: ConnectionStore,
    output: Output,
    node: NewProjectTarget | undefined,
): Promise<boolean> {
    const connection = node?.connection ?? (await pickConnection(connections));
    if (connection === undefined) {
        return false;
    }
    const project = await vscode.window.showInputBox({
        prompt: `Name of the new project on ${connection}`,
        ignoreFocusOut: true,
        validateInput: (value) => (isProjectName(value) ? undefined : "3 to 64 letters, digits, _ and -"),
    });
    if (project === undefined) {
        return false;
    }
    const quotas = await askQuotas(project);
    if (quotas === undefined) {
        return false;
    }
    const named = Object.keys(quotas);
    await connections.use(connection, (client) =>
        client.project(project).create(named.length === 0 ? undefined : quotas),
    );
    const how = named.length === 0 ? "the server default quotas" : `its own ${named.join(", ")}`;
    output.info(`created the project ${project} on ${connection} with ${how}`);
    void vscode.window.showInformationMessage(`Created ${project} on ${connection}.`);
    return true;
}
