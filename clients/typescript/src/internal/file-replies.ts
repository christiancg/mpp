import {
    FileKind,
    type DirectoryCreated,
    type FileMoved,
    type FileRange,
    type FileInfo,
    type FileWritten,
} from "../files/types.js";
import { booleanOf, numberOf, textOf } from "./response-decoder.js";
import type { Json, JsonObject } from "./values-codec.js";

function text(frame: JsonObject, field: string): string {
    return textOf(frame[field]) ?? "";
}

function whole(frame: JsonObject, field: string): number {
    return numberOf(frame[field]) ?? 0;
}

export function decodeBase64(content: string): Uint8Array {
    const decoded = Buffer.from(content, "base64");
    const bytes = new Uint8Array(decoded.byteLength);
    bytes.set(decoded);
    return bytes;
}

export function bytesToText(bytes: Uint8Array): string {
    return Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength).toString("utf8");
}

export function written(frame: JsonObject): FileWritten {
    return { path: text(frame, "path"), version: text(frame, "version"), sizeBytes: whole(frame, "sizeBytes") };
}

export function range<C>(frame: JsonObject, content: C): FileRange<C> {
    return {
        path: text(frame, "path"),
        version: text(frame, "version"),
        sizeBytes: whole(frame, "sizeBytes"),
        offset: whole(frame, "offset"),
        content,
        eof: booleanOf(frame.eof, true),
    };
}

export function stat(frame: JsonObject): FileInfo {
    return {
        path: text(frame, "path"),
        kind: frame.kind === FileKind.DIRECTORY ? FileKind.DIRECTORY : FileKind.FILE,
        sizeBytes: whole(frame, "sizeBytes"),
        version: text(frame, "version"),
        updatedAt: whole(frame, "updatedAt"),
    };
}

function isObject(node: Json): node is JsonObject {
    return typeof node === "object" && node !== null && !Array.isArray(node);
}

export function entries(frame: JsonObject): FileInfo[] {
    const node = frame.entries;
    return Array.isArray(node) ? node.filter(isObject).map(stat) : [];
}

export function moved(frame: JsonObject): FileMoved {
    return { path: text(frame, "path"), version: text(frame, "version"), movedCount: whole(frame, "movedCount") };
}

export function directoryCreated(frame: JsonObject): DirectoryCreated {
    return { path: text(frame, "path"), version: text(frame, "version"), createdCount: whole(frame, "createdCount") };
}
