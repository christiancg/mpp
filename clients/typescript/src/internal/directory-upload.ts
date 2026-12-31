import { createReadStream, type Dirent } from "node:fs";
import { readdir, stat } from "node:fs/promises";
import { join } from "node:path";
import { FileKind, type DirectoryUploadResult, type FileInfo, type DirectoryUploadOptions } from "../files/types.js";
import type { UploadSource } from "./chunked-upload.js";

export interface DirectorySink {
    makeDirectory(path: string): Promise<unknown>;
    upload(path: string, source: UploadSource): Promise<unknown>;
    list(path: string): AsyncIterable<FileInfo>;
    delete(path: string, recursive: boolean): Promise<number>;
}

export interface LocalTree {
    readonly directories: readonly string[];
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
    const directories: string[] = [];
    const files: string[] = [];
    const pending = [""];
    for (let directory = pending.pop(); directory !== undefined; directory = pending.pop()) {
        for (const entry of await readdir(join(local, directory), { withFileTypes: true })) {
            const relative = directory === "" ? entry.name : `${directory}/${entry.name}`;
            const kind = await kindOf(join(local, relative), entry);
            if (kind === "directory") {
                directories.push(relative);
                pending.push(relative);
            } else if (kind === "file") {
                files.push(relative);
            }
        }
    }
    return { directories: directories.sort(byPath), files: files.sort(byPath) };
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

function insideDeleted(relative: string, deletedDirectories: ReadonlySet<string>): boolean {
    for (let slash = relative.indexOf("/"); slash !== -1; slash = relative.indexOf("/", slash + 1)) {
        if (deletedDirectories.has(relative.slice(0, slash))) {
            return true;
        }
    }
    return false;
}

async function deleteExtras(sink: DirectorySink, root: string, tree: LocalTree): Promise<number> {
    const kept = new Set([...tree.directories, ...tree.files]);
    const listed: FileInfo[] = [];
    for await (const entry of sink.list(root)) {
        listed.push(entry);
    }
    listed.sort((left, right) => byPath(left.path, right.path));
    const deletedDirectories = new Set<string>();
    let deletedCount = 0;
    for (const entry of listed) {
        const relative = relativeTo(root, entry.path);
        if (relative === undefined || kept.has(relative) || insideDeleted(relative, deletedDirectories)) {
            continue;
        }
        const directory = entry.kind === FileKind.DIRECTORY;
        deletedCount += await sink.delete(entry.path, directory);
        if (directory) {
            deletedDirectories.add(relative);
        }
    }
    return deletedCount;
}

async function requireDirectory(local: string): Promise<void> {
    const found = await stat(local).catch(() => undefined);
    if (found?.isDirectory() !== true) {
        throw new TypeError(`not a directory: ${local}`);
    }
}

export async function uploadDirectory(
    sink: DirectorySink,
    local: string,
    remote: string,
    options: DirectoryUploadOptions,
): Promise<DirectoryUploadResult> {
    await requireDirectory(local);
    const tree = await walk(local);
    const root = remoteRoot(remote);
    await sink.makeDirectory(root);
    for (const directory of tree.directories) {
        await sink.makeDirectory(under(root, directory));
    }
    for (const file of tree.files) {
        await sink.upload(under(root, file), createReadStream(join(local, file)));
    }
    const deletedCount = options.deleteExtra === true ? await deleteExtras(sink, root, tree) : 0;
    return { uploadedCount: tree.files.length, deletedCount };
}
