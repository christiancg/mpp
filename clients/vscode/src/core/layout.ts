export const ItemKind = {
    PROCEDURE: "procedure",
    SHARED_MODULE: "sharedModule",
    ENTRYPOINT: "entrypoint",
    MIDDLEWARE: "middleware",
    STATIC_MOUNT: "staticMount",
    SCHEDULE: "schedule",
    RESOURCE: "resource",
    SERVICE_SOURCE: "serviceSource",
    TRIGGER: "trigger",
    SCHEMA: "schema",
    INDEXES: "indexes",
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
export const INDEXES_NAME = "indexes";
export const SCRIPT_RUNS_COLLECTION = "script_runs";

export const NAME_PATTERN = "^[A-Za-z0-9_-]{3,64}$";
export const NAME_RULE = "3 to 64 letters, digits, _ and -";
export const IDENTIFIER_RULE = "1 to 64 letters, digits, _ and -";

const NAME = new RegExp(NAME_PATTERN);
const IDENTIFIER = /^[A-Za-z0-9_-]{1,64}$/;
const FORBIDDEN_FILE_CHARACTERS = /[\\:*?"<>|%#]|[^ -~]/;

type NamedKind =
    | "procedure"
    | "sharedModule"
    | "entrypoint"
    | "middleware"
    | "staticMount"
    | "schedule"
    | "resource"
    | "serviceSource";

interface Placement {
    readonly folder: string;
    readonly extension: string;
}

const PLACEMENTS: Readonly<Record<NamedKind, Placement>> = {
    procedure: { folder: "procedures", extension: ".js" },
    sharedModule: { folder: "shared", extension: ".js" },
    entrypoint: { folder: "entrypoints", extension: ".json" },
    middleware: { folder: "middlewares", extension: ".json" },
    staticMount: { folder: "mounts", extension: ".json" },
    schedule: { folder: "schedules", extension: ".json" },
    resource: { folder: "resources", extension: ".json" },
    serviceSource: { folder: "resources", extension: ".js" },
};

const NAMED_PLACEMENTS = Object.entries(PLACEMENTS).map(([kind, placement]) => ({
    kind: kind as ItemKind,
    ...placement,
}));

export const MIRRORED_FOLDERS = [
    ...new Set(NAMED_PLACEMENTS.map((placement) => placement.folder)),
    "collections",
    FILES_FOLDER,
    "data",
];

export function kindLabel(kind: ItemKind): string {
    return kind.replaceAll(/[A-Z]/g, (letter) => ` ${letter.toLowerCase()}`);
}

export function isIdentifier(text: string): boolean {
    return IDENTIFIER.test(text);
}

export function nameProblem(name: string): string | undefined {
    return NAME.test(name) ? undefined : NAME_RULE;
}

export function identifierProblem(text: string): string | undefined {
    return isIdentifier(text) ? undefined : IDENTIFIER_RULE;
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
    return isIdentifier(name) ? name : undefined;
}

function collectionItem(segments: readonly string[]): MirrorItem | undefined {
    const [collection, second, third, extra] = segments;
    if (collection === undefined || !isIdentifier(collection) || extra !== undefined) {
        return undefined;
    }
    if (second === `${SCHEMA_NAME}.json` && third === undefined) {
        return { kind: ItemKind.SCHEMA, name: SCHEMA_NAME, collection };
    }
    if (second === `${INDEXES_NAME}.json` && third === undefined) {
        return { kind: ItemKind.INDEXES, name: INDEXES_NAME, collection };
    }
    if (second === "triggers" && third !== undefined) {
        const name = withExtension(third, ".json");
        return name === undefined ? undefined : { kind: ItemKind.TRIGGER, name, collection };
    }
    return undefined;
}

function documentItem(segments: readonly string[]): MirrorItem | undefined {
    const [collection, fileName, extra] = segments;
    if (collection === undefined || fileName === undefined || extra !== undefined || !isIdentifier(collection)) {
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
    const [fileName, extra] = rest;
    if (fileName === undefined || extra !== undefined) {
        return undefined;
    }
    for (const placement of NAMED_PLACEMENTS.filter((candidate) => candidate.folder === folder)) {
        const name = withExtension(fileName, placement.extension);
        if (name !== undefined) {
            return { kind: placement.kind, name };
        }
    }
    return undefined;
}

export function companionOf(item: MirrorItem): MirrorItem | undefined {
    switch (item.kind) {
        case ItemKind.RESOURCE:
            return { kind: ItemKind.SERVICE_SOURCE, name: item.name };
        case ItemKind.SERVICE_SOURCE:
            return { kind: ItemKind.RESOURCE, name: item.name };
        default:
            return undefined;
    }
}

export function pathOf(item: MirrorItem): string {
    switch (item.kind) {
        case ItemKind.FILE:
            return `${FILES_FOLDER}${item.name}`;
        case ItemKind.SCHEMA:
            return `collections/${item.collection ?? ""}/${SCHEMA_NAME}.json`;
        case ItemKind.INDEXES:
            return `collections/${item.collection ?? ""}/${INDEXES_NAME}.json`;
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
