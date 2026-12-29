import { createReadStream, type Dirent } from "node:fs";
import { readdir, stat } from "node:fs/promises";
import { join } from "node:path";
import { FileKind, type DirectoryUploadResult, type FileStat, type UploadDirectoryOptions } from "../files/types.js";
import type { UploadSource } from "./chunked-upload.js";

export interface DirectorySink {
    makeDirectory(path: string): Promise<unknown>;
    upload(path: string, source: UploadSource): Promise<unknown>;
    list(path: string): AsyncIterable<FileStat>;
    delete(path: string, recursive: boolean): Promise<number>;
}

export interface LocalTree {
    readonly folders: readonly string[];
    readonly files: readonly string[];
}

type LocalKind = "directory" | "file" | undefined;

function byPath(left: string, right: string): number {
    if (left < right) {
        return -1;
    }
    return left > right ? 1 : 0;
}

async function kindOf(absolute: string, entry: Dirent): Promise<LocalKind> {
    if (entry.isDirectory()) {
        return "directory";
    }
    if (entry.isFile()) {
        return "file";
    }
    if (!entry.isSymbolicLink()) {
        return undefined;
    }
    const target = await stat(absolute).catch(() => undefined);
    return target?.isFile() === true ? "file" : undefined;
}

export async function walk(local: string): Promise<LocalTree> {
    const folders: string[] = [];
    const files: string[] = [];
    const pending = [""];
    for (let folder = pending.pop(); folder !== undefined; folder = pending.pop()) {
        for (const entry of await readdir(join(local, folder), { withFileTypes: true })) {
            const relative = folder === "" ? entry.name : `${folder}/${entry.name}`;
            const kind = await kindOf(join(local, relative), entry);
            if (kind === "directory") {
                folders.push(relative);
                pending.push(relative);
            } else if (kind === "file") {
                files.push(relative);
            }
        }
    }
    return { folders: folders.sort(byPath), files: files.sort(byPath) };
}

export function remoteRoot(remote: string): string {
    const segments: string[] = [];
    for (const segment of remote.split("/")) {
        if (segment === "" || segment === ".") {
            continue;
        }
        if (segment === ".." && segments.length > 0 && segments.at(-1) !== "..") {
            segments.pop();
        } else {
            segments.push(segment);
        }
    }
    return `/${segments.join("/")}`;
}

function under(root: string, relative: string): string {
    return root === "/" ? `/${relative}` : `${root}/${relative}`;
}

function relativeTo(root: string, path: string): string | undefined {
    const prefix = root === "/" ? "/" : `${root}/`;
    return path.startsWith(prefix) && path.length > prefix.length ? path.slice(prefix.length) : undefined;
}

function insideDeleted(relative: string, deletedFolders: ReadonlySet<string>): boolean {
    for (let slash = relative.indexOf("/"); slash !== -1; slash = relative.indexOf("/", slash + 1)) {
        if (deletedFolders.has(relative.slice(0, slash))) {
            return true;
        }
    }
    return false;
}

async function deleteExtras(sink: DirectorySink, root: string, tree: LocalTree): Promise<number> {
    const kept = new Set([...tree.folders, ...tree.files]);
    const listed: FileStat[] = [];
    for await (const entry of sink.list(root)) {
        listed.push(entry);
    }
    listed.sort((left, right) => byPath(left.path, right.path));
    const deletedFolders = new Set<string>();
    let deleted = 0;
    for (const entry of listed) {
        const relative = relativeTo(root, entry.path);
        if (relative === undefined || kept.has(relative) || insideDeleted(relative, deletedFolders)) {
            continue;
        }
        const folder = entry.kind === FileKind.DIRECTORY;
        deleted += await sink.delete(entry.path, folder);
        if (folder) {
            deletedFolders.add(relative);
        }
    }
    return deleted;
}

async function requireFolder(local: string): Promise<void> {
    const found = await stat(local).catch(() => undefined);
    if (found?.isDirectory() !== true) {
        throw new TypeError(`not a directory: ${local}`);
    }
}

export async function uploadDirectory(
    sink: DirectorySink,
    local: string,
    remote: string,
    options: UploadDirectoryOptions,
): Promise<DirectoryUploadResult> {
    await requireFolder(local);
    const tree = await walk(local);
    const root = remoteRoot(remote);
    await sink.makeDirectory(root);
    for (const folder of tree.folders) {
        await sink.makeDirectory(under(root, folder));
    }
    for (const file of tree.files) {
        await sink.upload(under(root, file), createReadStream(join(local, file)));
    }
    const deleted = options.deleteExtra === true ? await deleteExtras(sink, root, tree) : 0;
    return { uploaded: tree.files.length, deleted };
}
