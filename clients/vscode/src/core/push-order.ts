import { ItemKind, type MirrorItem } from "./layout.js";

const IMPORT = /["']procedures\/([A-Za-z0-9_-]+)["']/g;

const KIND_RANK: Readonly<Record<ItemKind, number>> = {
    procedure: 0,
    serviceSource: 1,
    resource: 2,
    schema: 3,
    indexes: 4,
    trigger: 5,
    schedule: 6,
    entrypoint: 7,
    middleware: 8,
    mount: 9,
    file: 10,
    document: 11,
    sharedModule: 12,
};

export function importsOf(source: string): Set<string> {
    return new Set([...source.matchAll(IMPORT)].map((match) => match[1] ?? ""));
}

export function procedureOrder(sources: ReadonlyMap<string, string>): string[] {
    const names = [...sources.keys()].sort();
    const imports = new Map(names.map((name) => [name, importsOf(sources.get(name) ?? "")]));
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

function compareWithin(left: MirrorItem, right: MirrorItem, procedureRank: ReadonlyMap<string, number>): number {
    if (left.kind === ItemKind.PROCEDURE && right.kind === ItemKind.PROCEDURE) {
        return (procedureRank.get(left.name) ?? 0) - (procedureRank.get(right.name) ?? 0);
    }
    const byCollection = (left.collection ?? "").localeCompare(right.collection ?? "");
    return byCollection !== 0 ? byCollection : left.name.localeCompare(right.name);
}

export function sortForWrite<T extends Ordered>(entries: readonly T[], procedures: readonly string[]): T[] {
    const procedureRank = new Map(procedures.map((name, index) => [name, index]));
    return [...entries].sort(
        (left, right) =>
            KIND_RANK[left.item.kind] - KIND_RANK[right.item.kind] ||
            compareWithin(left.item, right.item, procedureRank),
    );
}

export function sortForDelete<T extends Ordered>(entries: readonly T[], procedures: readonly string[]): T[] {
    return sortForWrite(entries, procedures).reverse();
}
