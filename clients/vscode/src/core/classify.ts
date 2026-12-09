import { ItemKind } from "./layout.js";
import type { BaseEntry, Version } from "./state.js";

export const SHARED_MODULE_REFUSAL = "Shared modules are saved by an admin with SAVE_SHARED_MODULE";

export const ItemStatus = {
    UNCHANGED: "unchanged",
    LOCAL_MODIFIED: "localModified",
    REMOTE_MODIFIED: "remoteModified",
    CONFLICT: "conflict",
    LOCAL_ONLY: "localOnly",
    REMOTE_ONLY: "remoteOnly",
    LOCAL_DELETED: "localDeleted",
    REMOTE_DELETED: "remoteDeleted",
    BOTH_DELETED: "bothDeleted",
} as const;
export type ItemStatus = (typeof ItemStatus)[keyof typeof ItemStatus];

export interface RemoteVersion {
    readonly version: Version;
    readonly hash?: string;
}

function classifyUnsynced(localHash: string | undefined, remote: RemoteVersion | undefined): ItemStatus {
    if (localHash === undefined) {
        return remote === undefined ? ItemStatus.BOTH_DELETED : ItemStatus.REMOTE_ONLY;
    }
    if (remote === undefined) {
        return ItemStatus.LOCAL_ONLY;
    }
    return remote.hash === localHash ? ItemStatus.UNCHANGED : ItemStatus.CONFLICT;
}

export function classify(
    localHash: string | undefined,
    base: BaseEntry | undefined,
    remote: RemoteVersion | undefined,
): ItemStatus {
    if (base === undefined) {
        return classifyUnsynced(localHash, remote);
    }
    const localChanged = localHash !== undefined && localHash !== base.hash;
    const remoteChanged = remote !== undefined && remote.version !== base.version;
    if (localHash === undefined) {
        if (remote === undefined) {
            return ItemStatus.BOTH_DELETED;
        }
        return remoteChanged ? ItemStatus.CONFLICT : ItemStatus.LOCAL_DELETED;
    }
    if (remote === undefined) {
        return localChanged ? ItemStatus.CONFLICT : ItemStatus.REMOTE_DELETED;
    }
    if (localChanged && remoteChanged) {
        return remote.hash === localHash ? ItemStatus.REMOTE_MODIFIED : ItemStatus.CONFLICT;
    }
    if (localChanged) {
        return ItemStatus.LOCAL_MODIFIED;
    }
    return remoteChanged ? ItemStatus.REMOTE_MODIFIED : ItemStatus.UNCHANGED;
}

export function isServerOwned(kind: ItemKind): boolean {
    return kind === ItemKind.SHARED_MODULE;
}

export function classifyServerOwned(
    localHash: string | undefined,
    base: BaseEntry | undefined,
    remote: RemoteVersion | undefined,
): ItemStatus {
    if (remote === undefined) {
        if (localHash === undefined) {
            return ItemStatus.BOTH_DELETED;
        }
        return base === undefined ? ItemStatus.LOCAL_ONLY : ItemStatus.REMOTE_DELETED;
    }
    if (localHash === remote.hash) {
        return ItemStatus.UNCHANGED;
    }
    if (base === undefined) {
        return localHash === undefined ? ItemStatus.REMOTE_ONLY : ItemStatus.REMOTE_MODIFIED;
    }
    const remoteChanged = remote.version !== base.version;
    if (localHash === undefined) {
        return remoteChanged ? ItemStatus.REMOTE_MODIFIED : ItemStatus.LOCAL_DELETED;
    }
    return remoteChanged || localHash === base.hash ? ItemStatus.REMOTE_MODIFIED : ItemStatus.LOCAL_MODIFIED;
}
