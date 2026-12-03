import type { Document } from "mpp-client";
import { classify, ItemStatus, type RemoteVersion } from "./classify.js";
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

export interface PushPlan {
    readonly writes: readonly Entry[];
    readonly deletes: readonly Entry[];
    readonly skippedDeletes: readonly Entry[];
    readonly conflicts: readonly Entry[];
}

const PULLED: ReadonlySet<ItemStatus> = new Set([
    ItemStatus.REMOTE_MODIFIED,
    ItemStatus.REMOTE_ONLY,
    ItemStatus.REMOTE_DELETED,
    ItemStatus.BOTH_DELETED,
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
        entries.push({ path, item, status: classify(localHash, base, remote), localHash, base, remote });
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

export function pullPlan(
    entries: readonly Entry[],
    options: { readonly only?: ReadonlySet<string>; readonly caseInsensitive?: boolean } = {},
): PullPlan {
    const collisions =
        options.caseInsensitive === true
            ? caseCollisions(entries.filter((entry) => entry.remote !== undefined).map((entry) => entry.path))
            : [];
    const colliding = new Set(collisions);
    const selected = wanted(entries, options.only);
    return {
        apply: selected.filter(
            (entry) =>
                !colliding.has(entry.path) &&
                (PULLED.has(entry.status) || (entry.status === ItemStatus.UNCHANGED && entry.base === undefined)),
        ),
        conflicts: selected.filter((entry) => entry.status === ItemStatus.CONFLICT),
        collisions,
    };
}

export function pushPlan(
    entries: readonly Entry[],
    options: { readonly only?: ReadonlySet<string>; readonly allowDeletes?: boolean } = {},
): PushPlan {
    const selected = wanted(entries, options.only);
    const deleted = selected.filter((entry) => entry.status === ItemStatus.LOCAL_DELETED);
    return {
        writes: selected.filter(
            (entry) => entry.status === ItemStatus.LOCAL_MODIFIED || entry.status === ItemStatus.LOCAL_ONLY,
        ),
        deletes: options.allowDeletes === true ? deleted : [],
        skippedDeletes: options.allowDeletes === true ? [] : deleted,
        conflicts: selected.filter((entry) => entry.status === ItemStatus.CONFLICT),
    };
}
