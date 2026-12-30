import { createReadStream, existsSync } from "node:fs";
import { readdir, rmdir } from "node:fs/promises";
import { basename, join } from "node:path";
import * as vscode from "vscode";
import { MppError, type MppClient, type ProjectFiles } from "mpp-client";
import { fileNameProblem, filePathIn, movedPaths, movePathProblem } from "../core/creation.js";
import { FILES_FOLDER, ItemKind } from "../core/layout.js";
import { writeLocal } from "../core/local.js";
import type { ConnectionStore } from "./connection-store.js";
import type { MirrorCommands } from "./mirror-commands.js";
import type { Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";
import type { TreeNode } from "./server-tree.js";
import { pickProject } from "./targets.js";

export type FileTarget = Extract<TreeNode, { type: "group" } | { type: "directory" }>;

export type MoveTarget = Extract<TreeNode, { type: "directory" } | { type: "item" }>;

const FILE_ALREADY_EXISTS = "409-20";

function movable(argument: unknown): MoveTarget | undefined {
    if (typeof argument !== "object" || argument === null) {
        return undefined;
    }
    const node = argument as TreeNode;
    return node.type === "directory" || (node.type === "item" && node.item.kind === ItemKind.FILE) ? node : undefined;
}

const REPLACE = "Replace";
const SKIP = "Skip";

interface Destination {
    readonly connection: string;
    readonly project: string;
    readonly directory: string;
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
                      openLabel: `Upload to ${target.directory}`,
                  });
        if (target === undefined || picked === undefined || picked.length === 0) {
            return false;
        }
        const wanted = picked.map((uri) => ({
            local: uri.fsPath,
            path: filePathIn(target.directory, basename(uri.fsPath)),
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

    async move(argument: unknown): Promise<boolean> {
        const node = movable(argument);
        if (node === undefined) {
            throw new Error("pick a file or directory of a project's Files in the Servers view to rename or move");
        }
        const from = node.type === "directory" ? node.path : node.item.name;
        const nameStart = from.lastIndexOf("/") + 1;
        const to = await vscode.window.showInputBox({
            prompt: `New path of ${from}`,
            value: from,
            valueSelection: [nameStart, from.length],
            validateInput: (value) => (value === from ? "the same path" : movePathProblem(value)),
        });
        if (to === undefined) {
            return false;
        }
        const files = (client: MppClient): ProjectFiles => client.project(node.project).files();
        try {
            await this.#connections.use(node.connection, (client) =>
                files(client).move(from, to, { createParents: true }),
            );
        } catch (failure) {
            if (!(failure instanceof MppError && failure.rawCode === FILE_ALREADY_EXISTS)) {
                throw failure;
            }
            const replace = await vscode.window.showWarningMessage(
                `${to} already exists on ${node.project}. Replace it?`,
                { modal: true },
                REPLACE,
            );
            if (replace !== REPLACE) {
                return false;
            }
            await this.#connections.use(node.connection, (client) =>
                files(client).move(from, to, { createParents: true, overwrite: true }),
            );
        }
        this.#output.info(`moved ${from} to ${to} on ${node.project}@${node.connection}`);
        const mirror = this.#mirrors.of(node.connection, node.project);
        if (mirror !== undefined) {
            await this.#mirrors.pull(mirror, movedPaths(Object.keys(mirror.state.items), from, to));
            if (node.type === "directory") {
                await removeEmptyDirectories(this.#mirrors.uriOf(mirror, `${FILES_FOLDER}${from}`).fsPath);
            }
        }
        return true;
    }

    async newDirectory(node: FileTarget | undefined): Promise<boolean> {
        const target = await this.#destination(node);
        const name = target === undefined ? undefined : await askFileName("directory");
        if (target === undefined || name === undefined) {
            return false;
        }
        const path = filePathIn(target.directory, name);
        await this.#connections.use(target.connection, (client) =>
            client.project(target.project).files().makeDirectory(path),
        );
        this.#output.info(`created the directory ${path} on ${target.project}@${target.connection}`);
        return true;
    }

    async newFile(node: FileTarget | undefined): Promise<void> {
        const mirror = await this.#mirrorCommands.mirrorFor(node);
        const name = mirror === undefined ? undefined : await askFileName("file");
        if (mirror === undefined || name === undefined) {
            return;
        }
        const path = `${FILES_FOLDER}${filePathIn(node?.type === "directory" ? node.path : "/", name)}`;
        const uri = this.#mirrors.uriOf(mirror, path);
        if (existsSync(uri.fsPath)) {
            await vscode.window.showTextDocument(uri);
            throw new Error(`${path} already exists, so it was opened instead`);
        }
        await writeLocal(mirror.root, path, new Uint8Array());
        this.#mirrorCommands.schedulePush(uri);
        await vscode.window.showTextDocument(uri);
    }

    async #destination(node: FileTarget | undefined): Promise<Destination | undefined> {
        if (node !== undefined) {
            return {
                connection: node.connection,
                project: node.project,
                directory: node.type === "directory" ? node.path : "/",
            };
        }
        const picked = await pickProject(this.#connections);
        return picked === undefined ? undefined : { ...picked, directory: "/" };
    }

    async #namesIn(target: Destination): Promise<Set<string>> {
        const names = new Set<string>();
        await this.#connections.use(target.connection, async (client) => {
            for await (const stat of client.project(target.project).files().list(target.directory)) {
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

async function removeEmptyDirectories(directory: string): Promise<void> {
    const entries = await readdir(directory, { withFileTypes: true }).catch(() => []);
    for (const entry of entries.filter((candidate) => candidate.isDirectory())) {
        await removeEmptyDirectories(join(directory, entry.name));
    }
    await rmdir(directory).catch(() => undefined);
}
