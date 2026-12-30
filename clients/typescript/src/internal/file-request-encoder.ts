import type {
    FileDeleteOptions,
    FileListOptions,
    FileMoveOptions,
    FileWriteOptions,
    StaticMountDefinition,
} from "../files/types.js";
import { request } from "./request-encoder.js";
import type { Json, JsonObject } from "./values-codec.js";

export type FileEncoding = "base64" | "utf8";

export const DEFAULT_LIST_PAGE_SIZE = 1000;

export interface FileContent {
    readonly text: string;
    readonly encoding: FileEncoding;
}

export function fileContent(content: Uint8Array | string): FileContent {
    return typeof content === "string"
        ? { text: content, encoding: "utf8" }
        : {
              text: Buffer.from(content.buffer, content.byteOffset, content.byteLength).toString("base64"),
              encoding: "base64",
          };
}

export function writeFile(project: string, path: string, content: FileContent, options: FileWriteOptions): JsonObject {
    return {
        ...request("WRITE_FILE", project),
        path,
        content: content.text,
        encoding: content.encoding,
        mode: options.mode ?? "REPLACE",
        createParents: options.createParents ?? true,
        ...(options.ifVersion === undefined ? {} : { ifVersion: options.ifVersion }),
    };
}

export function readFile(
    project: string,
    path: string,
    offset: number,
    length: number,
    encoding: FileEncoding,
): JsonObject {
    return { ...request("READ_FILE", project), path, offset, length, encoding };
}

export function statFile(project: string, path: string): JsonObject {
    return { ...request("STAT_FILE", project), path };
}

export function listFiles(
    project: string,
    path: string,
    options: FileListOptions,
    after: string | undefined,
): JsonObject {
    return {
        ...request("LIST_FILES", project),
        path,
        recursive: options.recursive ?? false,
        limit: options.pageSize ?? DEFAULT_LIST_PAGE_SIZE,
        ...(after === undefined ? {} : { after }),
    };
}

export function deleteFile(project: string, path: string, options: FileDeleteOptions): JsonObject {
    return { ...request("DELETE_FILE", project), path, recursive: options.recursive ?? false };
}

export function moveFile(project: string, from: string, to: string, options: FileMoveOptions): JsonObject {
    return {
        ...request("MOVE_FILE", project),
        from,
        to,
        overwrite: options.overwrite ?? false,
        createParents: options.createParents ?? true,
    };
}

export function makeDirectory(project: string, path: string): JsonObject {
    return { ...request("MAKE_DIRECTORY", project), path, createParents: true };
}

function optional(field: string, value: Json | undefined): JsonObject {
    return value === undefined ? {} : { [field]: value };
}

export function saveStaticMount(project: string, mount: StaticMountDefinition): JsonObject {
    return {
        ...request("SAVE_STATIC_MOUNT", project),
        name: mount.name,
        pathPrefix: mount.pathPrefix,
        directory: mount.directory,
        ...optional("indexFile", mount.indexFile),
        ...optional("fallbackFile", mount.fallbackFile),
        ...optional("cacheControl", mount.cacheControl),
        ...optional("serveHidden", mount.serveHidden),
        ...optional("description", mount.description),
        ...optional("enabled", mount.enabled),
        ...optional("ifVersion", mount.ifVersion),
    };
}

export function deleteStaticMount(project: string, name: string): JsonObject {
    return { ...request("DELETE_STATIC_MOUNT", project), name };
}

export function listStaticMounts(project: string): JsonObject {
    return request("LIST_STATIC_MOUNTS", project);
}
