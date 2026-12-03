import { mkdir, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { itemOf, MIRRORED_FOLDERS } from "./layout.js";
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

export async function writeLocal(root: string, path: string, content: Uint8Array): Promise<void> {
    const target = join(root, path);
    await mkdir(dirname(target), { recursive: true });
    await writeFile(target, content);
}

export async function removeLocal(root: string, path: string): Promise<void> {
    await rm(join(root, path), { force: true });
}
