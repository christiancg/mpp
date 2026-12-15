import type { Document } from "mpp-client";
import type { MirrorItem } from "./layout.js";
import type { Listing, RemoteEntry } from "./plans.js";
import { sha256, type BaseEntry, type Version } from "./state.js";

export class RemoteChangedError extends Error {
    constructor(path: string) {
        super(`${path} changed on the server since it was last synced`);
        this.name = "RemoteChangedError";
    }
}

export interface ProjectGateway {
    readonly project: string;
    listing(documents: readonly MirrorItem[]): Promise<Listing>;
    entry(item: MirrorItem): Promise<RemoteEntry | undefined>;
    read(item: MirrorItem): Promise<Uint8Array | undefined>;
    write(
        item: MirrorItem,
        content: Uint8Array,
        base: BaseEntry | undefined,
        info: Document | undefined,
        companion?: Uint8Array,
        dropIndexes?: boolean,
    ): Promise<Version>;
    remove(item: MirrorItem): Promise<void>;
    listCollections(): Promise<readonly string[]>;
    createCollection(name: string): Promise<void>;
}

const CONTENT_VERSION_PREFIX = "sha:";

export function contentVersion(content: Uint8Array): string {
    return `${CONTENT_VERSION_PREFIX}${sha256(content)}`;
}
