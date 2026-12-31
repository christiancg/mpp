import type { Document } from "../document.js";

export const FileKind = { FILE: "FILE", DIRECTORY: "DIRECTORY" } as const;
export type FileKind = (typeof FileKind)[keyof typeof FileKind];

export const FileWriteMode = { REPLACE: "REPLACE", CREATE: "CREATE", APPEND: "APPEND" } as const;
export type FileWriteMode = (typeof FileWriteMode)[keyof typeof FileWriteMode];

export interface FileWriteOptions {
    readonly mode?: FileWriteMode;
    readonly createParents?: boolean;
    readonly ifVersion?: string;
}

export interface FileListOptions {
    readonly recursive?: boolean;
    readonly pageSize?: number;
    readonly after?: string;
}

export interface FileDeleteOptions {
    readonly recursive?: boolean;
}

export interface FileMoveOptions {
    readonly overwrite?: boolean;
    readonly createParents?: boolean;
}

export interface DirectoryUploadOptions {
    readonly deleteExtra?: boolean;
}

export interface DirectoryUploadResult {
    readonly uploadedCount: number;
    readonly deletedCount: number;
}

export interface FileWritten {
    readonly path: string;
    readonly version: string;
    readonly sizeBytes: number;
}

export interface FileRange<C> {
    readonly path: string;
    readonly version: string;
    readonly sizeBytes: number;
    readonly offset: number;
    readonly content: C;
    readonly eof: boolean;
}

export interface FileInfo {
    readonly path: string;
    readonly kind: FileKind;
    readonly sizeBytes: number;
    readonly version: string;
    readonly updatedAt: number;
}

export interface FileMoved {
    readonly path: string;
    readonly version: string;
    readonly movedCount: number;
}

export interface DirectoryCreated {
    readonly path: string;
    readonly version: string;
    readonly createdCount: number;
}

export interface StaticMountDefinition {
    readonly name: string;
    readonly pathPrefix: string;
    readonly directory: string;
    readonly indexFile?: string;
    readonly fallbackFile?: string;
    readonly cacheControl?: string;
    readonly serveHidden?: boolean;
    readonly description?: string;
    readonly enabled?: boolean;
    readonly ifVersion?: number;
}

export interface StaticMountSaved {
    readonly version: number;
}

export interface StaticMountInfo {
    readonly name: string;
    readonly pathPrefix: string;
    readonly directory: string;
    readonly url: string;
    readonly indexFile: string | undefined;
    readonly fallbackFile: string | undefined;
    readonly cacheControl: string;
    readonly serveHidden: boolean;
    readonly enabled: boolean;
    readonly version: number;
    readonly definer: string | undefined;
    readonly description: string | undefined;
    readonly createdAt: number;
    readonly updatedAt: number;
    readonly updatedBy: string | undefined;
    readonly disabledReason: string | undefined;
    readonly raw: Document;
}
