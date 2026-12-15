import type { Document, Project } from "mpp-client";
import { bytesOf, CodecError, decodeIndexes, encodeIndexes, textOf } from "./codecs.js";
import { contentVersion, RemoteChangedError } from "./gateway.js";
import { INDEXES_NAME, ItemKind, pathOf, RUN_HISTORY_COLLECTION, type MirrorItem } from "./layout.js";
import { readLocal } from "./local.js";
import type { Entry, IndexDrop, PushPlan, RemoteEntry } from "./plans.js";
import { sha256, type BaseEntry, type Version } from "./state.js";

function recordsOf(value: unknown): Record<string, unknown>[] {
    return Array.isArray(value)
        ? value.filter(
              (item): item is Record<string, unknown> =>
                  typeof item === "object" && item !== null && !Array.isArray(item),
          )
        : [];
}

function stringsOf(value: unknown): string[] {
    return Array.isArray(value) ? value.filter((item): item is string => typeof item === "string") : [];
}

export function indexesIn(stats: Document, project: string): Map<string, string[]> {
    const found = new Map<string, string[]>();
    for (const listed of recordsOf(stats.projects).filter((candidate) => candidate.name === project)) {
        for (const collection of recordsOf(listed.collections)) {
            const name = collection.name;
            const fields = stringsOf(collection.indexes);
            if (typeof name === "string" && name !== RUN_HISTORY_COLLECTION && fields.length > 0) {
                found.set(name, [...new Set(fields)].sort());
            }
        }
    }
    return found;
}

function versionOf(fields: readonly string[] | undefined): Version {
    return fields === undefined || fields.length === 0 ? "" : contentVersion(bytesOf(encodeIndexes(fields)));
}

function entryOf(fields: readonly string[]): RemoteEntry {
    const content = bytesOf(encodeIndexes(fields));
    return { version: contentVersion(content), hash: sha256(content), content };
}

function itemFor(collection: string): MirrorItem {
    return { kind: ItemKind.INDEXES, name: INDEXES_NAME, collection };
}

function fieldsOf(item: MirrorItem, content: Uint8Array | undefined): string[] {
    return content === undefined ? [] : decodeIndexes(item, textOf(pathOf(item), content));
}

function describe(drop: IndexDrop): string {
    return `drop index ${drop.field} on ${drop.collection}`;
}

function dropsOf(item: MirrorItem, path: string, fields: readonly string[]): IndexDrop[] {
    const collection = item.collection ?? "";
    return fields.map((field) => ({ path, collection, field }));
}

export function syncedHash(item: MirrorItem, content: Uint8Array, version: Version): string {
    if (item.kind !== ItemKind.INDEXES || version === versionOf(fieldsOf(item, content))) {
        return sha256(content);
    }
    return String(version);
}

async function pendingDrops(root: string, entry: Entry): Promise<IndexDrop[]> {
    try {
        const local = fieldsOf(entry.item, await readLocal(root, entry.path));
        const extra = fieldsOf(entry.item, entry.remote?.content).filter((field) => !local.includes(field));
        return dropsOf(entry.item, entry.path, extra);
    } catch (failure) {
        if (failure instanceof CodecError) {
            return [];
        }
        throw failure;
    }
}

export async function withIndexDrops(root: string, plan: PushPlan): Promise<PushPlan> {
    const drops: IndexDrop[] = [];
    for (const entry of plan.writes.filter((candidate) => candidate.item.kind === ItemKind.INDEXES)) {
        drops.push(...(await pendingDrops(root, entry)));
    }
    return { ...plan, indexDrops: drops };
}

export function deletionsOf(plan: PushPlan): string[] {
    const deleted = plan.deletes.flatMap((entry) => {
        const fields = entry.item.kind === ItemKind.INDEXES ? fieldsOf(entry.item, entry.remote?.content) : [];
        return fields.length === 0 ? [entry.path] : dropsOf(entry.item, entry.path, fields).map(describe);
    });
    return [...deleted, ...plan.indexDrops.map(describe)];
}

export class IndexMirror {
    readonly #remote: Project;

    constructor(remote: Project) {
        this.#remote = remote;
    }

    async list(entries: Map<string, RemoteEntry>): Promise<void> {
        for (const [collection, fields] of await this.#listIndexes()) {
            entries.set(pathOf(itemFor(collection)), entryOf(fields));
        }
    }

    async entry(item: MirrorItem): Promise<RemoteEntry | undefined> {
        const fields = await this.#currentIndexes(item);
        return fields === undefined ? undefined : entryOf(fields);
    }

    async write(item: MirrorItem, text: string, base: BaseEntry | undefined, dropExtras: boolean): Promise<Version> {
        const fields = decodeIndexes(item, text);
        const current = (await this.#currentIndexes(item)) ?? [];
        if (versionOf(current) !== (base?.version ?? "")) {
            throw new RemoteChangedError(pathOf(item));
        }
        const indexes = this.#remote.collection(item.collection ?? "").indexes();
        const [first, ...rest] = fields.filter((field) => !current.includes(field));
        if (first !== undefined) {
            await indexes.create(first, ...rest);
        }
        if (dropExtras) {
            for (const extra of current.filter((field) => !fields.includes(field))) {
                await indexes.drop(extra);
            }
        }
        return versionOf(await this.#currentIndexes(item));
    }

    async remove(item: MirrorItem): Promise<void> {
        const indexes = this.#remote.collection(item.collection ?? "").indexes();
        for (const field of (await this.#currentIndexes(item)) ?? []) {
            await indexes.drop(field);
        }
    }

    async #listIndexes(): Promise<Map<string, string[]>> {
        return indexesIn(await this.#remote.stats(), this.#remote.name);
    }

    async #currentIndexes(item: MirrorItem): Promise<string[] | undefined> {
        return (await this.#listIndexes()).get(item.collection ?? "");
    }
}
