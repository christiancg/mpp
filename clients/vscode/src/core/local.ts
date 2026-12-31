import { chmod, mkdir, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { basename, dirname, join } from "node:path";
import { ItemKind, itemOf, MIRRORED_FOLDERS } from "./layout.js";
import { sha256 } from "./state.js";

async function entriesOf(folder: string): Promise<{ name: string; isDirectory: boolean }[]> {
    try {
        const entries = await readdir(folder, { withFileTypes: true });
        return entries.map((entry) => ({ name: entry.name, isDirectory: entry.isDirectory() }));
    } catch (failure) {
        if ((failure as NodeJS.ErrnoException).code === "ENOENT") {
            return [];
        }
        throw failure;
    }
}

async function walk(root: string, relative: string, found: string[]): Promise<void> {
    for (const entry of await entriesOf(join(root, relative))) {
        const path = `${relative}/${entry.name}`;
        if (entry.isDirectory) {
            await walk(root, path, found);
        } else if (itemOf(path) !== undefined) {
            found.push(path);
        }
    }
}

async function subfoldersOf(folder: string): Promise<string[]> {
    const entries = await entriesOf(folder).catch(() => []);
    return entries.filter((entry) => entry.isDirectory).map((entry) => join(folder, entry.name));
}

export async function directoriesIn(root: string): Promise<string[]> {
    const found = [root];
    const pending = (await subfoldersOf(root)).filter((folder) => !/^(\..*|node_modules)$/.test(basename(folder)));
    for (let folder = pending.pop(); folder !== undefined; folder = pending.pop()) {
        found.push(folder);
        pending.push(...(await subfoldersOf(folder)));
    }
    return found.sort();
}

export async function localPaths(root: string): Promise<string[]> {
    const found: string[] = [];
    for (const folder of MIRRORED_FOLDERS) {
        await walk(root, folder, found);
    }
    return found.sort();
}

export async function scanLocal(root: string): Promise<Map<string, string>> {
    const hashes = new Map<string, string>();
    for (const path of await localPaths(root)) {
        hashes.set(path, sha256(await readLocal(root, path)));
    }
    return hashes;
}

export async function readLocal(root: string, path: string): Promise<Uint8Array> {
    return new Uint8Array(await readFile(join(root, path)));
}

export async function readLocalIfPresent(root: string, path: string): Promise<Uint8Array | undefined> {
    try {
        return await readLocal(root, path);
    } catch (failure) {
        if ((failure as NodeJS.ErrnoException).code === "ENOENT") {
            return undefined;
        }
        throw failure;
    }
}

const READ_ONLY = 0o444;
const WRITABLE = 0o644;

function isReadOnly(path: string): boolean {
    return itemOf(path)?.kind === ItemKind.SHARED_MODULE;
}

async function makeWritable(target: string): Promise<void> {
    try {
        await chmod(target, WRITABLE);
    } catch (failure) {
        if ((failure as NodeJS.ErrnoException).code !== "ENOENT") {
            throw failure;
        }
    }
}

export async function writeLocal(
    root: string,
    path: string,
    content: Uint8Array,
    writableShared = false,
): Promise<void> {
    const target = join(root, path);
    await mkdir(dirname(target), { recursive: true });
    if (!isReadOnly(path)) {
        await writeFile(target, content);
        return;
    }
    await makeWritable(target);
    await writeFile(target, content);
    if (!writableShared) {
        await chmod(target, READ_ONLY);
    }
}

export async function removeLocal(root: string, path: string): Promise<void> {
    const target = join(root, path);
    if (isReadOnly(path)) {
        await makeWritable(target);
    }
    await rm(target, { force: true });
}
