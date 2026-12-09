export const ItemKind = {
    PROCEDURE: "procedure",
    SHARED_MODULE: "sharedModule",
    ENTRYPOINT: "entrypoint",
    MIDDLEWARE: "middleware",
    MOUNT: "mount",
    SCHEDULE: "schedule",
    TRIGGER: "trigger",
    SCHEMA: "schema",
    FILE: "file",
    DOCUMENT: "document",
} as const;
export type ItemKind = (typeof ItemKind)[keyof typeof ItemKind];

export interface MirrorItem {
    readonly kind: ItemKind;
    readonly name: string;
    readonly collection?: string;
}

export const STATE_FOLDER = ".mpp";
export const FILES_FOLDER = "files";
export const SCHEMA_NAME = "schema";

const NAME = /^[A-Za-z0-9_-]{1,64}$/;
const FORBIDDEN_FILE_CHARACTERS = /[\\:*?"<>|%#]|[^ -~]/;

type NamedKind = "procedure" | "sharedModule" | "entrypoint" | "middleware" | "mount" | "schedule";

const PLACEMENTS: Readonly<Record<NamedKind, { readonly folder: string; readonly extension: string }>> = {
    procedure: { folder: "procedures", extension: ".js" },
    sharedModule: { folder: "shared", extension: ".js" },
    entrypoint: { folder: "entrypoints", extension: ".json" },
    middleware: { folder: "middlewares", extension: ".json" },
    mount: { folder: "mounts", extension: ".json" },
    schedule: { folder: "schedules", extension: ".json" },
};

const NAMED_FOLDERS = new Map(
    Object.entries(PLACEMENTS).map(([kind, { folder, extension }]) => [folder, { kind: kind as ItemKind, extension }]),
);

export const MIRRORED_FOLDERS = [...NAMED_FOLDERS.keys(), "collections", FILES_FOLDER, "data"];

export function isName(name: string): boolean {
    return NAME.test(name);
}

export function normalizePath(relativePath: string): string {
    return relativePath.replaceAll("\\", "/");
}

export function remoteFilePath(relativePath: string): string {
    return relativePath.slice(FILES_FOLDER.length);
}

function isFilePath(segments: readonly string[]): boolean {
    return (
        segments.length > 0 &&
        segments.every(
            (segment) =>
                segment !== "" && segment !== "." && segment !== ".." && !FORBIDDEN_FILE_CHARACTERS.test(segment),
        )
    );
}

function withExtension(fileName: string, extension: string): string | undefined {
    if (!fileName.endsWith(extension)) {
        return undefined;
    }
    const name = fileName.slice(0, -extension.length);
    return isName(name) ? name : undefined;
}

function collectionItem(segments: readonly string[]): MirrorItem | undefined {
    const [collection, second, third, extra] = segments;
    if (collection === undefined || !isName(collection) || extra !== undefined) {
        return undefined;
    }
    if (second === `${SCHEMA_NAME}.json` && third === undefined) {
        return { kind: ItemKind.SCHEMA, name: SCHEMA_NAME, collection };
    }
    if (second === "triggers" && third !== undefined) {
        const name = withExtension(third, ".json");
        return name === undefined ? undefined : { kind: ItemKind.TRIGGER, name, collection };
    }
    return undefined;
}

function documentItem(segments: readonly string[]): MirrorItem | undefined {
    const [collection, fileName, extra] = segments;
    if (collection === undefined || fileName === undefined || extra !== undefined || !isName(collection)) {
        return undefined;
    }
    const name = withExtension(fileName, ".json");
    return name === undefined ? undefined : { kind: ItemKind.DOCUMENT, name, collection };
}

export function itemOf(relativePath: string): MirrorItem | undefined {
    const [folder, ...rest] = normalizePath(relativePath).split("/");
    if (folder === FILES_FOLDER) {
        return isFilePath(rest) ? { kind: ItemKind.FILE, name: `/${rest.join("/")}` } : undefined;
    }
    if (folder === "collections") {
        return collectionItem(rest);
    }
    if (folder === "data") {
        return documentItem(rest);
    }
    const named = folder === undefined ? undefined : NAMED_FOLDERS.get(folder);
    const [fileName, extra] = rest;
    if (named === undefined || fileName === undefined || extra !== undefined) {
        return undefined;
    }
    const name = withExtension(fileName, named.extension);
    return name === undefined ? undefined : { kind: named.kind, name };
}

export function pathOf(item: MirrorItem): string {
    switch (item.kind) {
        case ItemKind.FILE:
            return `${FILES_FOLDER}${item.name}`;
        case ItemKind.SCHEMA:
            return `collections/${item.collection ?? ""}/${SCHEMA_NAME}.json`;
        case ItemKind.TRIGGER:
            return `collections/${item.collection ?? ""}/triggers/${item.name}.json`;
        case ItemKind.DOCUMENT:
            return `data/${item.collection ?? ""}/${item.name}.json`;
        default: {
            const placement = PLACEMENTS[item.kind];
            return `${placement.folder}/${item.name}${placement.extension}`;
        }
    }
}
