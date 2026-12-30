import { ItemKind, type MirrorItem } from "./layout.js";

export type ImportFolder = "procedures" | "shared";

export interface ImportOrders {
    readonly procedures: readonly string[];
    readonly sharedModules: readonly string[];
}

const IMPORTS: Readonly<Record<ImportFolder, RegExp>> = {
    procedures: /["']procedures\/([A-Za-z0-9_-]+)["']/g,
    shared: /["']shared\/([A-Za-z0-9_-]+)["']/g,
};

const KIND_RANK: Readonly<Record<ItemKind, number>> = {
    sharedModule: 0,
    procedure: 1,
    serviceSource: 2,
    resource: 3,
    schema: 4,
    indexes: 5,
    trigger: 6,
    schedule: 7,
    entrypoint: 8,
    middleware: 9,
    staticMount: 10,
    file: 11,
    document: 12,
};

export function importsOf(source: string, folder: ImportFolder): Set<string> {
    return new Set([...source.matchAll(IMPORTS[folder])].map((match) => match[1] ?? ""));
}

export function importOrder(sources: ReadonlyMap<string, string>, folder: ImportFolder): string[] {
    const names = [...sources.keys()].sort();
    const imports = new Map(names.map((name) => [name, importsOf(sources.get(name) ?? "", folder)]));
    const emitted = new Set<string>();
    while (emitted.size < names.length) {
        const pending = names.filter((name) => !emitted.has(name));
        const ready = pending.find((name) =>
            [...(imports.get(name) ?? [])].every(
                (imported) => imported === name || emitted.has(imported) || !sources.has(imported),
            ),
        );
        emitted.add(ready ?? pending[0] ?? "");
    }
    return [...emitted];
}

export interface Ordered {
    readonly item: MirrorItem;
}

type Ranks = Partial<Record<ItemKind, ReadonlyMap<string, number>>>;

function ranksOf(names: readonly string[]): ReadonlyMap<string, number> {
    return new Map(names.map((name, index) => [name, index]));
}

function compareWithin(left: MirrorItem, right: MirrorItem, ranks: Ranks): number {
    const rank = ranks[left.kind];
    if (rank !== undefined) {
        return (rank.get(left.name) ?? 0) - (rank.get(right.name) ?? 0);
    }
    const byCollection = (left.collection ?? "").localeCompare(right.collection ?? "");
    return byCollection !== 0 ? byCollection : left.name.localeCompare(right.name);
}

export function sortForWrite<T extends Ordered>(entries: readonly T[], orders: ImportOrders): T[] {
    const ranks: Ranks = {
        [ItemKind.PROCEDURE]: ranksOf(orders.procedures),
        [ItemKind.SHARED_MODULE]: ranksOf(orders.sharedModules),
    };
    return [...entries].sort(
        (left, right) =>
            KIND_RANK[left.item.kind] - KIND_RANK[right.item.kind] || compareWithin(left.item, right.item, ranks),
    );
}

export function sortForDelete<T extends Ordered>(entries: readonly T[], orders: ImportOrders): T[] {
    return sortForWrite(entries, orders).reverse();
}
