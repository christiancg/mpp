import type { Document } from "mpp-client";
import { classify, classifyServerOwned, isServerOwned, ItemStatus, type RemoteVersion } from "./classify.js";
import { itemOf, type ItemKind, type MirrorItem } from "./layout.js";
import type { BaseEntry, MirrorState } from "./state.js";

export interface RemoteEntry extends RemoteVersion {
    readonly content?: Uint8Array;
    readonly info?: Document;
}

export interface Listing {
    readonly entries: ReadonlyMap<string, RemoteEntry>;
    readonly forbidden: ReadonlySet<ItemKind>;
}

export interface Entry {
    readonly path: string;
    readonly item: MirrorItem;
    readonly status: ItemStatus;
    readonly localHash: string | undefined;
    readonly base: BaseEntry | undefined;
    readonly remote: RemoteEntry | undefined;
}

export interface PullPlan {
    readonly apply: readonly Entry[];
    readonly conflicts: readonly Entry[];
    readonly collisions: readonly string[];
}

export interface IndexDrop {
    readonly path: string;
    readonly collection: string;
    readonly field: string;
    readonly text: boolean;
}

export interface PushPlan {
    readonly writes: readonly Entry[];
    readonly refused: readonly Entry[];
    readonly deletes: readonly Entry[];
    readonly skippedDeletes: readonly Entry[];
    readonly conflicts: readonly Entry[];
    readonly indexDrops: readonly IndexDrop[];
}

const PULLED: ReadonlySet<ItemStatus> = new Set([
    ItemStatus.REMOTE_MODIFIED,
    ItemStatus.REMOTE_ONLY,
    ItemStatus.REMOTE_DELETED,
    ItemStatus.BOTH_DELETED,
]);

const RESTORED: ReadonlySet<ItemStatus> = new Set([ItemStatus.LOCAL_MODIFIED, ItemStatus.LOCAL_DELETED]);

const LOCAL_CHANGES: ReadonlySet<ItemStatus> = new Set([
    ItemStatus.LOCAL_MODIFIED,
    ItemStatus.LOCAL_ONLY,
    ItemStatus.LOCAL_DELETED,
]);

export function statusesOf(local: ReadonlyMap<string, string>, state: MirrorState, listing: Listing): Entry[] {
    const paths = new Set([...local.keys(), ...Object.keys(state.items), ...listing.entries.keys()]);
    const entries: Entry[] = [];
    for (const path of [...paths].sort()) {
        const item = itemOf(path);
        if (item === undefined || listing.forbidden.has(item.kind)) {
            continue;
        }
        const localHash = local.get(path);
        const base = state.items[path];
        const remote = listing.entries.get(path);
        const status = (isServerOwned(item.kind) ? classifyServerOwned : classify)(localHash, base, remote);
        entries.push({ path, item, status, localHash, base, remote });
    }
    return entries;
}

export function caseCollisions(paths: Iterable<string>): string[] {
    const byFolded = new Map<string, Set<string>>();
    for (const path of paths) {
        const folded = path.toLowerCase();
        byFolded.set(folded, (byFolded.get(folded) ?? new Set()).add(path));
    }
    return [...byFolded.values()]
        .filter((group) => group.size > 1)
        .flatMap((group) => [...group])
        .sort();
}

function wanted(entries: readonly Entry[], only: ReadonlySet<string> | undefined): readonly Entry[] {
    return only === undefined ? entries : entries.filter((entry) => only.has(entry.path));
}

function pulled(entry: Entry, writableShared: boolean): boolean {
    return (
        PULLED.has(entry.status) ||
        (entry.status === ItemStatus.UNCHANGED && entry.base === undefined) ||
        (!writableShared && isServerOwned(entry.item.kind) && RESTORED.has(entry.status))
    );
}

export function pullPlan(
    entries: readonly Entry[],
    options: {
        readonly only?: ReadonlySet<string>;
        readonly caseInsensitive?: boolean;
        readonly writableShared?: boolean;
    } = {},
): PullPlan {
    const collisions =
        options.caseInsensitive === true
            ? caseCollisions(entries.filter((entry) => entry.remote !== undefined).map((entry) => entry.path))
            : [];
    const colliding = new Set(collisions);
    const selected = wanted(entries, options.only);
    return {
        apply: selected.filter((entry) => !colliding.has(entry.path) && pulled(entry, options.writableShared === true)),
        conflicts: selected.filter((entry) => entry.status === ItemStatus.CONFLICT),
        collisions,
    };
}

export function hasLocalChanges(entries: readonly Entry[]): boolean {
    return entries.some(
        (entry) =>
            !isServerOwned(entry.item.kind) &&
            (LOCAL_CHANGES.has(entry.status) || entry.status === ItemStatus.CONFLICT),
    );
}

export function changesSharedModules(entries: readonly Entry[]): boolean {
    return entries.some((entry) => isServerOwned(entry.item.kind) && LOCAL_CHANGES.has(entry.status));
}

export function pushPlan(
    entries: readonly Entry[],
    options: {
        readonly only?: ReadonlySet<string>;
        readonly allowDeletes?: boolean;
        readonly writableShared?: boolean;
    } = {},
): PushPlan {
    const chosen = wanted(entries, options.only);
    const pushable = (entry: Entry): boolean => options.writableShared === true || !isServerOwned(entry.item.kind);
    const selected = chosen.filter(pushable);
    const deleted = selected.filter((entry) => entry.status === ItemStatus.LOCAL_DELETED);
    return {
        writes: selected.filter(
            (entry) => entry.status === ItemStatus.LOCAL_MODIFIED || entry.status === ItemStatus.LOCAL_ONLY,
        ),
        refused: chosen.filter((entry) => !pushable(entry) && LOCAL_CHANGES.has(entry.status)),
        deletes: options.allowDeletes === true ? deleted : [],
        skippedDeletes: options.allowDeletes === true ? [] : deleted,
        conflicts: selected.filter((entry) => entry.status === ItemStatus.CONFLICT),
        indexDrops: [],
    };
}
