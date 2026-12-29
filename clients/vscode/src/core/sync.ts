import { ErrorCode, MppError } from "mpp-client";
import { SHARED_MODULE_REFUSAL } from "./classify.js";
import { CodecError } from "./codecs.js";
import { RemoteChangedError, type ProjectGateway } from "./gateway.js";
import { syncedHash } from "./indexes.js";
import { companionOf, ItemKind, itemOf, pathOf, type MirrorItem } from "./layout.js";
import { localPaths, readLocal, readLocalIfPresent, removeLocal, scanLocal, writeLocal } from "./local.js";
import { statusesOf, type Entry, type PullPlan, type PushPlan } from "./plans.js";
import { importOrder, sortForDelete, sortForWrite, type ImportOrders } from "./push-order.js";
import { sha256, updateState, type BaseEntry, type MirrorState } from "./state.js";

export type PushOutcome =
    | { readonly path: string; readonly kind: "pushed"; readonly version: number | string }
    | { readonly path: string; readonly kind: "deleted" }
    | { readonly path: string; readonly kind: "conflict"; readonly message: string }
    | {
          readonly path: string;
          readonly kind: "refused";
          readonly message: string;
          readonly code: string | undefined;
          readonly line: number | undefined;
          readonly column: number | undefined;
      };

export interface PullResult {
    readonly state: MirrorState;
    readonly pulled: readonly string[];
    readonly removed: readonly string[];
}

export interface PushResult {
    readonly state: MirrorState;
    readonly outcomes: readonly PushOutcome[];
}

const PARSE_POSITION = /at line: (\d+), column: (\d+)/;
const CLIENT_ERROR_PREFIX = "4";
const CHANGED_ON_SERVER: ReadonlySet<string | undefined> = new Set([
    ErrorCode.DEFINITION_VERSION_CONFLICT,
    ErrorCode.DOCUMENT_ALREADY_EXISTS,
    ErrorCode.FILE_VERSION_CONFLICT,
]);

export async function trackedDocuments(root: string, state: MirrorState): Promise<MirrorItem[]> {
    const paths = new Set([...Object.keys(state.items), ...(await localPaths(root))]);
    return [...paths]
        .map((path) => itemOf(path))
        .filter((item): item is MirrorItem => item?.kind === ItemKind.DOCUMENT);
}

export async function inspect(root: string, state: MirrorState, gateway: ProjectGateway): Promise<Entry[]> {
    const listing = await gateway.listing(await trackedDocuments(root, state));
    return statusesOf(await scanLocal(root), state, listing);
}

export async function inspectOne(
    root: string,
    state: MirrorState,
    gateway: ProjectGateway,
    path: string,
): Promise<Entry | undefined> {
    const item = itemOf(path);
    if (item === undefined) {
        return undefined;
    }
    const local = new Map<string, string>();
    const content = await readLocal(root, path).catch(() => undefined);
    if (content !== undefined) {
        local.set(path, sha256(content));
    }
    const remote = await gateway.entry(item);
    const entries = new Map(remote === undefined ? [] : [[path, remote]]);
    const only = { ...state, items: state.items[path] === undefined ? {} : { [path]: state.items[path] } };
    return statusesOf(local, only, { entries, forbidden: new Set() })[0];
}

function changedOnServer(failure: unknown): failure is Error {
    return (
        failure instanceof RemoteChangedError || (failure instanceof MppError && CHANGED_ON_SERVER.has(failure.rawCode))
    );
}

function refusal(path: string, failure: unknown): PushOutcome | undefined {
    if (changedOnServer(failure)) {
        return { path, kind: "conflict", message: failure.message };
    }
    if (failure instanceof CodecError || failure instanceof TypeError || failure instanceof RangeError) {
        const message = failure instanceof CodecError && failure.path === path ? failure.problem : failure.message;
        return { path, kind: "refused", message, code: undefined, line: undefined, column: undefined };
    }
    if (failure instanceof MppError && failure.rawCode?.startsWith(CLIENT_ERROR_PREFIX) === true) {
        const position = PARSE_POSITION.exec(failure.message);
        return {
            path,
            kind: "refused",
            message: failure.message,
            code: failure.rawCode,
            line: position === null ? undefined : Number(position[1]),
            column: position === null ? undefined : Number(position[2]),
        };
    }
    return undefined;
}

class Session {
    readonly #items: Map<string, BaseEntry>;
    readonly #changes = new Map<string, BaseEntry | undefined>();
    readonly #root: string;
    readonly #state: MirrorState;

    constructor(root: string, state: MirrorState) {
        this.#root = root;
        this.#state = state;
        this.#items = new Map(Object.entries(state.items));
    }

    get state(): MirrorState {
        return { ...this.#state, items: Object.fromEntries(this.#items) };
    }

    set(path: string, entry: BaseEntry): void {
        this.#items.set(path, entry);
        this.#changes.set(path, entry);
    }

    delete(path: string): void {
        this.#items.delete(path);
        this.#changes.set(path, undefined);
    }

    changed(path: string): BaseEntry | undefined {
        return this.#changes.get(path);
    }

    save(): Promise<MirrorState> {
        return updateState(this.#root, this.#state, this.#changes);
    }
}

export async function pull(
    root: string,
    state: MirrorState,
    gateway: ProjectGateway,
    plan: PullPlan,
    writableShared = false,
): Promise<PullResult> {
    const session = new Session(root, state);
    const pulled: string[] = [];
    const removed: string[] = [];
    try {
        for (const entry of plan.apply) {
            if (entry.remote === undefined) {
                if (entry.localHash !== undefined) {
                    await removeLocal(root, entry.path);
                    removed.push(entry.path);
                }
                session.delete(entry.path);
                continue;
            }
            const content = entry.remote.content ?? (await gateway.read(entry.item));
            if (content === undefined) {
                continue;
            }
            await writeLocal(root, entry.path, content, writableShared);
            session.set(entry.path, { version: entry.remote.version, hash: sha256(content) });
            pulled.push(entry.path);
        }
    } finally {
        state = await session.save();
    }
    return { state, pulled, removed };
}

async function sourcesOf(
    root: string,
    entries: readonly Entry[],
    kind: ItemKind,
    local: boolean,
): Promise<Map<string, string>> {
    const sources = new Map<string, string>();
    for (const entry of entries.filter((candidate) => candidate.item.kind === kind)) {
        const content = local ? await readLocal(root, entry.path) : entry.remote?.content;
        sources.set(entry.item.name, new TextDecoder().decode(content));
    }
    return sources;
}

async function importOrders(root: string, entries: readonly Entry[], local: boolean): Promise<ImportOrders> {
    return {
        procedures: importOrder(await sourcesOf(root, entries, ItemKind.PROCEDURE, local), "procedures"),
        sharedModules: importOrder(await sourcesOf(root, entries, ItemKind.SHARED_MODULE, local), "shared"),
    };
}

async function trackCompanion(
    session: Session,
    gateway: ProjectGateway,
    companion: MirrorItem,
    content: Uint8Array,
): Promise<void> {
    const path = pathOf(companion);
    if (session.changed(path) !== undefined) {
        return;
    }
    const created = await gateway.entry(companion);
    if (created !== undefined) {
        session.set(path, { version: created.version, hash: sha256(content) });
    }
}

async function writeOne(
    root: string,
    session: Session,
    gateway: ProjectGateway,
    entry: Entry,
    base: BaseEntry | undefined,
    dropIndexes = false,
): Promise<PushOutcome> {
    try {
        const content = await readLocal(root, entry.path);
        const companion = companionOf(entry.item);
        const companionContent =
            companion === undefined ? undefined : await readLocalIfPresent(root, pathOf(companion));
        const version = await gateway.write(
            entry.item,
            content,
            base,
            entry.remote?.info,
            companionContent,
            dropIndexes,
        );
        session.set(entry.path, { version, hash: syncedHash(entry.item, content, version) });
        if (companion !== undefined && companionContent !== undefined && entry.remote === undefined) {
            await trackCompanion(session, gateway, companion, companionContent);
        }
        return { path: entry.path, kind: "pushed", version };
    } catch (failure) {
        const outcome = refusal(entry.path, failure);
        if (outcome === undefined) {
            throw failure;
        }
        return outcome;
    }
}

async function createMissingCollections(
    gateway: ProjectGateway,
    entries: readonly Entry[],
): Promise<Map<string, unknown>> {
    const wanted = new Set(
        entries.flatMap((entry) => (entry.item.collection === undefined ? [] : [entry.item.collection])),
    );
    const failures = new Map<string, unknown>();
    if (wanted.size === 0) {
        return failures;
    }
    let existing: ReadonlySet<string>;
    try {
        existing = new Set(await gateway.listCollections());
    } catch (failure) {
        wanted.forEach((collection) => failures.set(collection, failure));
        return failures;
    }
    for (const collection of [...wanted].filter((name) => !existing.has(name)).sort()) {
        try {
            await gateway.createCollection(collection);
        } catch (failure) {
            failures.set(collection, failure);
        }
    }
    return failures;
}

function collectionRefusal(entry: Entry, collection: string, failure: unknown): PushOutcome {
    const outcome = refusal(entry.path, failure);
    if (outcome === undefined) {
        throw failure;
    }
    return outcome.kind === "refused"
        ? { ...outcome, message: `cannot create the collection ${collection}: ${outcome.message}` }
        : outcome;
}

async function deleteOne(session: Session, gateway: ProjectGateway, entry: Entry): Promise<PushOutcome> {
    try {
        await gateway.remove(entry.item);
        session.delete(entry.path);
        return { path: entry.path, kind: "deleted" };
    } catch (failure) {
        const outcome = refusal(entry.path, failure);
        if (outcome === undefined) {
            throw failure;
        }
        return outcome;
    }
}

export async function push(
    root: string,
    state: MirrorState,
    gateway: ProjectGateway,
    plan: PushPlan,
): Promise<PushResult> {
    const session = new Session(root, state);
    const outcomes: PushOutcome[] = plan.refused.map((entry) => ({
        path: entry.path,
        kind: "refused",
        message: SHARED_MODULE_REFUSAL,
        code: undefined,
        line: undefined,
        column: undefined,
    }));
    try {
        const writeOrder = await importOrders(root, plan.writes, true);
        const uncreated = await createMissingCollections(gateway, plan.writes);
        for (const entry of sortForWrite(plan.writes, writeOrder)) {
            const written = session.changed(entry.path);
            const collection = entry.item.collection;
            const creation = collection === undefined ? undefined : uncreated.get(collection);
            if (collection !== undefined && creation !== undefined) {
                outcomes.push(collectionRefusal(entry, collection, creation));
                continue;
            }
            outcomes.push(
                written !== undefined && written.hash === entry.localHash
                    ? { path: entry.path, kind: "pushed", version: written.version }
                    : await writeOne(
                          root,
                          session,
                          gateway,
                          entry,
                          written ?? entry.base,
                          plan.indexDrops.some((drop) => drop.path === entry.path),
                      ),
            );
        }
        const deleteOrder = await importOrders(root, plan.deletes, false);
        for (const entry of sortForDelete(plan.deletes, deleteOrder)) {
            outcomes.push(await deleteOne(session, gateway, entry));
        }
    } finally {
        state = await session.save();
    }
    return { state, outcomes };
}

export async function overwrite(
    root: string,
    state: MirrorState,
    gateway: ProjectGateway,
    entry: Entry,
): Promise<PushResult> {
    const session = new Session(root, state);
    const base = entry.remote === undefined ? undefined : { version: entry.remote.version, hash: "" };
    let outcome: PushOutcome;
    try {
        outcome = await writeOne(root, session, gateway, entry, base);
    } finally {
        state = await session.save();
    }
    return { state, outcomes: [outcome] };
}

export async function takeServerVersion(
    root: string,
    state: MirrorState,
    gateway: ProjectGateway,
    entry: Entry,
): Promise<PullResult> {
    return pull(root, state, gateway, { apply: [entry], conflicts: [], collisions: [] });
}
