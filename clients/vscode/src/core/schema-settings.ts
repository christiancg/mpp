import {
    COLLECTION_SCHEMA,
    COLLECTION_SCHEMA_META,
    GUIDED_KINDS,
    type JsonSchema,
    MIRROR_SCHEMA_GLOBS,
    type SchemaTarget,
    schemaFor,
} from "./json-schemas.js";

export const SCHEMA_SCHEME = "mpp-schema";

export interface SchemaAssociation {
    readonly fileMatch: readonly string[];
    readonly url: string;
}

const SCHEMA_SUFFIX = ".schema.json";
const TARGETS: readonly SchemaTarget[] = [...GUIDED_KINDS, COLLECTION_SCHEMA];

export function schemaUrl(target: SchemaTarget): string {
    return `${SCHEMA_SCHEME}:/${target}${SCHEMA_SUFFIX}`;
}

export function targetOfSchemaUrl(url: string): SchemaTarget | undefined {
    return TARGETS.find((target) => schemaUrl(target) === url);
}

export function schemaContentOf(target: SchemaTarget): JsonSchema {
    return target === COLLECTION_SCHEMA ? { $ref: COLLECTION_SCHEMA_META } : schemaFor(target);
}

function isOwned(entry: unknown): entry is SchemaAssociation {
    if (typeof entry !== "object" || entry === null) {
        return false;
    }
    const { url, fileMatch } = entry as Record<string, unknown>;
    return (
        typeof url === "string" &&
        url.startsWith(`${SCHEMA_SCHEME}:`) &&
        Array.isArray(fileMatch) &&
        fileMatch.every((pattern) => typeof pattern === "string")
    );
}

function rootOf(pattern: string, target: SchemaTarget | undefined): string | undefined {
    const glob = Object.entries(MIRROR_SCHEMA_GLOBS).find(
        ([candidate, candidateTarget]) => candidateTarget === target && pattern.endsWith(`/${candidate}`),
    )?.[0];
    return glob === undefined ? undefined : pattern.slice(0, -(glob.length + 1));
}

export function rootsIn(entries: readonly unknown[]): string[] {
    const roots = entries
        .filter(isOwned)
        .flatMap((entry) => entry.fileMatch.map((pattern) => rootOf(pattern, targetOfSchemaUrl(entry.url))))
        .filter((root): root is string => root !== undefined && root !== "");
    return [...new Set(roots)].sort();
}

export function associationsFor(roots: readonly string[]): SchemaAssociation[] {
    const sorted = [...new Set(roots)].sort();
    if (sorted.length === 0) {
        return [];
    }
    return Object.entries(MIRROR_SCHEMA_GLOBS).map(([glob, target]) => ({
        fileMatch: sorted.map((root) => `${root}/${glob}`),
        url: schemaUrl(target),
    }));
}

export function withAssociations(entries: readonly unknown[], roots: readonly string[]): unknown[] {
    return [...entries.filter((entry) => !isOwned(entry)), ...associationsFor(roots)];
}
