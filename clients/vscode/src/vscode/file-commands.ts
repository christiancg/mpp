import { createReadStream, existsSync } from "node:fs";
import { basename } from "node:path";
import * as vscode from "vscode";
import { fileNameProblem, filePathIn } from "../core/creation.js";
import { FILES_FOLDER } from "../core/layout.js";
import { writeLocal } from "../core/local.js";
import type { ConnectionStore } from "./connection-store.js";
import type { MirrorCommands } from "./mirror-commands.js";
import type { Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";
import type { TreeNode } from "./server-tree.js";
import { pickProject } from "./targets.js";

export type FileTarget = Extract<TreeNode, { type: "group" } | { type: "folder" }>;

const REPLACE = "Replace";
const SKIP = "Skip";

interface Destination {
    readonly connection: string;
    readonly project: string;
    readonly folder: string;
}

export class FileCommands {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #mirrorCommands: MirrorCommands;
    readonly #output: Output;

    constructor(connections: ConnectionStore, mirrors: Mirrors, mirrorCommands: MirrorCommands, output: Output) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#mirrorCommands = mirrorCommands;
        this.#output = output;
    }

    async uploadFiles(node: FileTarget | undefined): Promise<boolean> {
        const target = await this.#destination(node);
        const picked =
            target === undefined
                ? undefined
                : await vscode.window.showOpenDialog({
                      canSelectMany: true,
                      openLabel: `Upload to ${target.folder}`,
                  });
        if (target === undefined || picked === undefined || picked.length === 0) {
            return false;
        }
        const wanted = picked.map((uri) => ({
            local: uri.fsPath,
            path: filePathIn(target.folder, basename(uri.fsPath)),
        }));
        const present = await this.#namesIn(target);
        const clashes = wanted.filter((file) => present.has(basename(file.path).toLowerCase()));
        const replace =
            clashes.length === 0 ||
            (await vscode.window.showWarningMessage(
                `Already on ${target.project}: ${clashes.map((file) => file.path).join(", ")}`,
                { modal: true },
                REPLACE,
                SKIP,
            )) === REPLACE;
        const uploads = replace ? wanted : wanted.filter((file) => !clashes.includes(file));
        await this.#connections.use(target.connection, async (client) => {
            for (const file of uploads) {
                await client.project(target.project).files().upload(file.path, createReadStream(file.local));
            }
        });
        this.#output.info(
            `uploaded ${uploads.map((file) => file.path).join(", ") || "nothing"} to ${target.project}@${target.connection}`,
        );
        const mirror = this.#mirrors.of(target.connection, target.project);
        if (mirror !== undefined && uploads.length > 0) {
            await this.#mirrors.pull(mirror, new Set(uploads.map((file) => `${FILES_FOLDER}${file.path}`)));
        }
        return true;
    }

    async newFolder(node: FileTarget | undefined): Promise<boolean> {
        const target = await this.#destination(node);
        const name = target === undefined ? undefined : await askFileName("folder");
        if (target === undefined || name === undefined) {
            return false;
        }
        const path = filePathIn(target.folder, name);
        await this.#connections.use(target.connection, (client) =>
            client.project(target.project).files().makeDirectory(path),
        );
        this.#output.info(`created the folder ${path} on ${target.project}@${target.connection}`);
        return true;
    }

    async newFile(node: FileTarget | undefined): Promise<void> {
        const mirror = await this.#mirrorCommands.mirrorFor(node);
        const name = mirror === undefined ? undefined : await askFileName("file");
        if (mirror === undefined || name === undefined) {
            return;
        }
        const path = `${FILES_FOLDER}${filePathIn(node?.type === "folder" ? node.path : "/", name)}`;
        const uri = this.#mirrors.uriOf(mirror, path);
        if (existsSync(uri.fsPath)) {
            await vscode.window.showTextDocument(uri);
            throw new Error(`${path} already exists, so it was opened instead`);
        }
        await writeLocal(mirror.root, path, new Uint8Array());
        await vscode.window.showTextDocument(uri);
    }

    async #destination(node: FileTarget | undefined): Promise<Destination | undefined> {
        if (node !== undefined) {
            return {
                connection: node.connection,
                project: node.project,
                folder: node.type === "folder" ? node.path : "/",
            };
        }
        const picked = await pickProject(this.#connections);
        return picked === undefined ? undefined : { ...picked, folder: "/" };
    }

    async #namesIn(target: Destination): Promise<Set<string>> {
        const names = new Set<string>();
        await this.#connections.use(target.connection, async (client) => {
            for await (const stat of client.project(target.project).files().list(target.folder)) {
                names.add(basename(stat.path).toLowerCase());
            }
        });
        return names;
    }
}

function askFileName(what: string): Thenable<string | undefined> {
    return vscode.window.showInputBox({
        prompt: `Name of the new ${what}`,
        validateInput: fileNameProblem,
    });
}
