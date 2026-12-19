import type { Document, Indexes, Project } from "mpp-client";
import { bytesOf, CodecError, decodeIndexes, encodeIndexes, sortedIndexes, textOf, type IndexSpec } from "./codecs.js";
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

export function indexesIn(stats: Document, project: string): Map<string, IndexSpec[]> {
    const found = new Map<string, IndexSpec[]>();
    for (const listed of recordsOf(stats.projects).filter((candidate) => candidate.name === project)) {
        for (const collection of recordsOf(listed.collections)) {
            const name = collection.name;
            const fields = stringsOf(collection.indexes);
            const text = stringsOf(collection.textIndexes);
            if (typeof name === "string" && name !== RUN_HISTORY_COLLECTION && fields.length + text.length > 0) {
                const unique = stringsOf(collection.uniqueIndexes);
                found.set(
                    name,
                    sortedIndexes([
                        ...fields.map((fieldName) => ({ fieldName, unique: unique.includes(fieldName), text: false })),
                        ...text.map((fieldName) => ({ fieldName, unique: false, text: true })),
                    ]),
                );
            }
        }
    }
    return found;
}

function versionOf(fields: readonly IndexSpec[] | undefined): Version {
    return fields === undefined || fields.length === 0 ? "" : contentVersion(bytesOf(encodeIndexes(fields)));
}

function entryOf(fields: readonly IndexSpec[]): RemoteEntry {
    const content = bytesOf(encodeIndexes(fields));
    return { version: contentVersion(content), hash: sha256(content), content };
}

function itemFor(collection: string): MirrorItem {
    return { kind: ItemKind.INDEXES, name: INDEXES_NAME, collection };
}

function indexesOf(item: MirrorItem, content: Uint8Array | undefined): IndexSpec[] {
    return content === undefined ? [] : decodeIndexes(item, textOf(pathOf(item), content));
}

function describe(drop: IndexDrop): string {
    return `drop ${drop.text ? "text index" : "index"} ${drop.field} on ${drop.collection}`;
}

function dropsOf(item: MirrorItem, path: string, indexes: readonly IndexSpec[]): IndexDrop[] {
    const collection = item.collection ?? "";
    return indexes.map(({ fieldName, text }) => ({ path, collection, field: fieldName, text }));
}

function sameIndex(a: IndexSpec, b: IndexSpec): boolean {
    return a.fieldName === b.fieldName && a.text === b.text;
}

function keeps(wanted: readonly IndexSpec[], held: IndexSpec): boolean {
    return wanted.some((index) => sameIndex(index, held) && (index.unique || !held.unique));
}

function satisfies(held: readonly IndexSpec[], wanted: IndexSpec): boolean {
    return held.some((index) => sameIndex(index, wanted) && (index.unique || !wanted.unique));
}

async function drop(indexes: Indexes, index: IndexSpec): Promise<void> {
    await (index.text ? indexes.dropText(index.fieldName) : indexes.drop(index.fieldName));
}

export function syncedHash(item: MirrorItem, content: Uint8Array, version: Version): string {
    if (item.kind !== ItemKind.INDEXES || version === versionOf(indexesOf(item, content))) {
        return sha256(content);
    }
    return String(version);
}

async function pendingDrops(root: string, entry: Entry): Promise<IndexDrop[]> {
    try {
        const local = indexesOf(entry.item, await readLocal(root, entry.path));
        const extra = indexesOf(entry.item, entry.remote?.content).filter((held) => !keeps(local, held));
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
        const fields = entry.item.kind === ItemKind.INDEXES ? indexesOf(entry.item, entry.remote?.content) : [];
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
        const wanted = decodeIndexes(item, text);
        const current = (await this.#currentIndexes(item)) ?? [];
        if (versionOf(current) !== (base?.version ?? "")) {
            throw new RemoteChangedError(pathOf(item));
        }
        const indexes = this.#remote.collection(item.collection ?? "").indexes();
        await this.#create(
            indexes,
            wanted.filter((index) => !satisfies(current, index)),
        );
        if (dropExtras) {
            const extras = current.filter((held) => !keeps(wanted, held));
            for (const extra of extras) {
                await drop(indexes, extra);
            }
            await this.#create(
                indexes,
                wanted.filter((index) => extras.some((extra) => sameIndex(extra, index))),
            );
        }
        return versionOf(await this.#currentIndexes(item));
    }

    async #create(indexes: Indexes, missing: readonly IndexSpec[]): Promise<void> {
        const [first, ...rest] = missing
            .filter((index) => !index.unique && !index.text)
            .map((index) => index.fieldName);
        if (first !== undefined) {
            await indexes.create(first, ...rest);
        }
        for (const unique of missing.filter((index) => index.unique)) {
            await indexes.createUnique(unique.fieldName);
        }
        for (const text of missing.filter((index) => index.text)) {
            await indexes.createText(text.fieldName);
        }
    }

    async remove(item: MirrorItem): Promise<void> {
        const indexes = this.#remote.collection(item.collection ?? "").indexes();
        for (const index of (await this.#currentIndexes(item)) ?? []) {
            await drop(indexes, index);
        }
    }

    async #listIndexes(): Promise<Map<string, IndexSpec[]>> {
        return indexesIn(await this.#remote.stats(), this.#remote.name);
    }

    async #currentIndexes(item: MirrorItem): Promise<IndexSpec[] | undefined> {
        return (await this.#listIndexes()).get(item.collection ?? "");
    }
}
