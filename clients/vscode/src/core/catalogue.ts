import {
    ErrorCode,
    ForbiddenError,
    NotFoundError,
    type Collection,
    type Stored,
    type Document,
    type EntrypointDefinition,
    type MiddlewareDefinition,
    type MppClient,
    type Project,
    type ProcedureDefinition,
    type ScheduleDefinition,
    type SharedModules,
    type StaticMountDefinition,
    type TriggerDefinition,
} from "mpp-client";
import {
    bytesOf,
    decodeDefinition,
    decodeDocument,
    decodeSchema,
    encodeDefinition,
    encodeDocument,
    isDefinitionKind,
    prettyJson,
    textOf,
    type DefinitionKind,
} from "./codecs.js";
import { contentVersion, RemoteChangedError, type ProjectGateway } from "./gateway.js";
import { IndexMirror } from "./indexes.js";
import { ItemKind, pathOf, SCRIPT_RUNS_COLLECTION, SCHEMA_NAME, type MirrorItem } from "./layout.js";
import type { Listing, RemoteEntry } from "./plans.js";
import { ResourceMirror } from "./resources.js";
import { SOURCE_HIDDEN, SOURCE_HIDDEN_CODE } from "./shared-modules.js";
import { sha256, type BaseEntry, type Version } from "./state.js";

export { SCRIPT_RUNS_COLLECTION } from "./layout.js";
export const UPLOAD_THRESHOLD_BYTES = 3 * 1024 * 1024;

const SCRIPT_KINDS = [
    ItemKind.PROCEDURE,
    ItemKind.ENTRYPOINT,
    ItemKind.MIDDLEWARE,
    ItemKind.SCHEDULE,
    ItemKind.TRIGGER,
];

interface Named {
    readonly name: string;
    readonly version: number;
    readonly collection?: string | undefined;
    readonly raw: Document;
}

function entryOf(content: Uint8Array, version: Version, info?: Document): RemoteEntry {
    return info === undefined
        ? { version, hash: sha256(content), content }
        : { version, hash: sha256(content), content, info };
}

async function* once(content: Uint8Array): AsyncGenerator<Uint8Array> {
    await Promise.resolve();
    yield content;
}

export class ClientGateway implements ProjectGateway {
    readonly #remote: Project;
    readonly #shared: SharedModules;
    readonly #resources: ResourceMirror;
    readonly #indexes: IndexMirror;

    constructor(remote: Project, shared: SharedModules) {
        this.#remote = remote;
        this.#shared = shared;
        this.#resources = new ResourceMirror(remote.resources());
        this.#indexes = new IndexMirror(remote);
    }

    static of(client: MppClient, project: string): ClientGateway {
        return new ClientGateway(client.project(project), client.sharedModules());
    }

    get project(): string {
        return this.#remote.name;
    }

    async listing(documents: readonly MirrorItem[]): Promise<Listing> {
        const entries = new Map<string, RemoteEntry>();
        const forbidden = new Set<ItemKind>();
        const guard = async (kinds: readonly ItemKind[], read: () => Promise<void>): Promise<void> => {
            try {
                await read();
            } catch (failure) {
                if (!(failure instanceof ForbiddenError)) {
                    throw failure;
                }
                kinds.forEach((kind) => forbidden.add(kind));
            }
        };
        await guard([ItemKind.PROCEDURE], () => this.#listProcedures(entries));
        await guard([ItemKind.SHARED_MODULE], () => this.#listShared(entries));
        await guard([ItemKind.RESOURCE, ItemKind.SERVICE_SOURCE], () => this.#resources.list(entries));
        await guard([ItemKind.ENTRYPOINT], () =>
            this.#listDefinitions(entries, ItemKind.ENTRYPOINT, this.#remote.entrypoints().list()),
        );
        await guard([ItemKind.MIDDLEWARE], () =>
            this.#listDefinitions(entries, ItemKind.MIDDLEWARE, this.#remote.middlewares().list()),
        );
        await guard([ItemKind.STATIC_MOUNT], () =>
            this.#listDefinitions(entries, ItemKind.STATIC_MOUNT, this.#remote.staticMounts().list()),
        );
        await guard([ItemKind.SCHEDULE], () =>
            this.#listDefinitions(entries, ItemKind.SCHEDULE, this.#remote.schedules().list({ includeArgs: true })),
        );
        await guard([ItemKind.TRIGGER], () =>
            this.#listDefinitions(entries, ItemKind.TRIGGER, this.#remote.listTriggers()),
        );
        await guard([ItemKind.SCHEMA], () => this.#listSchemas(entries));
        await guard([ItemKind.INDEXES], () => this.#indexes.list(entries));
        await guard([ItemKind.FILE], () => this.#listFiles(entries));
        await guard([ItemKind.DOCUMENT], () => this.#listDocuments(entries, documents));
        if (forbidden.has(ItemKind.PROCEDURE) && forbidden.has(ItemKind.ENTRYPOINT)) {
            SCRIPT_KINDS.forEach((kind) => forbidden.add(kind));
        }
        return { entries, forbidden };
    }

    async entry(item: MirrorItem): Promise<RemoteEntry | undefined> {
        const entries = new Map<string, RemoteEntry>();
        switch (item.kind) {
            case ItemKind.PROCEDURE:
                await this.#listProcedures(entries);
                break;
            case ItemKind.SHARED_MODULE:
                await this.#listShared(entries);
                break;
            case ItemKind.ENTRYPOINT:
                await this.#listDefinitions(entries, item.kind, this.#remote.entrypoints().list());
                break;
            case ItemKind.MIDDLEWARE:
                await this.#listDefinitions(entries, item.kind, this.#remote.middlewares().list());
                break;
            case ItemKind.STATIC_MOUNT:
                await this.#listDefinitions(entries, item.kind, this.#remote.staticMounts().list());
                break;
            case ItemKind.SCHEDULE:
                await this.#listDefinitions(entries, item.kind, this.#remote.schedules().list({ includeArgs: true }));
                break;
            case ItemKind.TRIGGER:
                await this.#listDefinitions(
                    entries,
                    item.kind,
                    this.#collectionOf(item).triggers().list(),
                    item.collection,
                );
                break;
            case ItemKind.RESOURCE:
            case ItemKind.SERVICE_SOURCE:
                return this.#resources.entry(item);
            case ItemKind.SCHEMA:
                return ClientGateway.#hashed(await this.#currentSchema(item));
            case ItemKind.INDEXES:
                return this.#indexes.entry(item);
            case ItemKind.DOCUMENT:
                return ClientGateway.#hashed(await this.#currentDocument(item));
            case ItemKind.FILE:
                return this.#fileEntry(item);
        }
        return entries.get(pathOf(item));
    }

    async read(item: MirrorItem): Promise<Uint8Array | undefined> {
        if (item.kind === ItemKind.FILE) {
            try {
                return await this.#remote.files().read(item.name);
            } catch (failure) {
                if (failure instanceof NotFoundError) {
                    return undefined;
                }
                throw failure;
            }
        }
        if (item.kind === ItemKind.SHARED_MODULE) {
            return this.#readShared(item);
        }
        if (item.kind === ItemKind.RESOURCE || item.kind === ItemKind.SERVICE_SOURCE) {
            return this.#resources.read(item);
        }
        return (await this.entry(item))?.content;
    }

    async write(
        item: MirrorItem,
        content: Uint8Array,
        base: BaseEntry | undefined,
        info: Document | undefined,
        companion?: Uint8Array,
        dropIndexes = false,
    ): Promise<Version> {
        const path = pathOf(item);
        switch (item.kind) {
            case ItemKind.SHARED_MODULE:
                return this.#writeShared(item, textOf(path, content), base);
            case ItemKind.RESOURCE:
            case ItemKind.SERVICE_SOURCE:
                return this.#resources.write(item, content, base, companion);
            case ItemKind.PROCEDURE:
                return this.#writeProcedure(item, textOf(path, content), base, info);
            case ItemKind.FILE:
                return this.#writeFile(item, content, base);
            case ItemKind.SCHEMA:
                return this.#writeSchema(item, textOf(path, content), base);
            case ItemKind.INDEXES:
                return this.#indexes.write(item, textOf(path, content), base, dropIndexes);
            case ItemKind.DOCUMENT:
                return this.#writeDocument(item, textOf(path, content), base);
            default:
                return this.#writeDefinition(item.kind, item, textOf(path, content), base);
        }
    }

    async remove(item: MirrorItem): Promise<void> {
        switch (item.kind) {
            case ItemKind.SHARED_MODULE:
                return this.#shared.delete(item.name);
            case ItemKind.PROCEDURE:
                return this.#remote.procedures().delete(item.name);
            case ItemKind.ENTRYPOINT:
                return this.#remote.entrypoints().delete(item.name);
            case ItemKind.MIDDLEWARE:
                return this.#remote.middlewares().delete(item.name);
            case ItemKind.STATIC_MOUNT:
                return this.#remote.staticMounts().delete(item.name);
            case ItemKind.SCHEDULE:
                return this.#remote.schedules().delete(item.name);
            case ItemKind.RESOURCE:
            case ItemKind.SERVICE_SOURCE:
                return this.#resources.remove(item);
            case ItemKind.TRIGGER:
                return this.#collectionOf(item).triggers().delete(item.name);
            case ItemKind.SCHEMA:
                return this.#collectionOf(item).schema().delete();
            case ItemKind.INDEXES:
                return this.#indexes.remove(item);
            case ItemKind.DOCUMENT:
                return this.#collectionOf(item).delete(item.name);
            case ItemKind.FILE:
                await this.#remote.files().delete(item.name);
        }
    }

    listCollections(): Promise<readonly string[]> {
        return this.#remote.listCollections();
    }

    createCollection(name: string): Promise<void> {
        return this.#remote.collection(name).create();
    }

    #collectionOf(item: MirrorItem): Collection<Document, Stored<Document>> {
        return this.#remote.collection(item.collection ?? "");
    }

    async #listProcedures(entries: Map<string, RemoteEntry>): Promise<void> {
        for (const procedure of await this.#remote.procedures().list({ includeSource: true })) {
            const path = pathOf({ kind: ItemKind.PROCEDURE, name: procedure.name });
            entries.set(path, entryOf(bytesOf(procedure.source ?? ""), procedure.version, procedure.raw));
        }
    }

    async #listShared(entries: Map<string, RemoteEntry>): Promise<void> {
        for (const module of await this.#shared.list({ project: this.#remote.name, includeSource: true })) {
            const path = pathOf({ kind: ItemKind.SHARED_MODULE, name: module.name });
            entries.set(path, entryOf(bytesOf(module.source ?? ""), module.version, module.raw));
        }
    }

    async #readShared(item: MirrorItem): Promise<Uint8Array | undefined> {
        try {
            return (await this.entry(item))?.content;
        } catch (failure) {
            if (failure instanceof ForbiddenError && failure.rawCode === SOURCE_HIDDEN_CODE) {
                return bytesOf(SOURCE_HIDDEN);
            }
            throw failure;
        }
    }

    async #listDefinitions(
        entries: Map<string, RemoteEntry>,
        kind: DefinitionKind,
        listed: Promise<readonly Named[]>,
        collection?: string,
    ): Promise<void> {
        for (const definition of await listed) {
            const content = bytesOf(encodeDefinition(kind, definition.raw));
            const owner = collection ?? definition.collection;
            const item =
                owner === undefined
                    ? { kind, name: definition.name }
                    : { kind, name: definition.name, collection: owner };
            entries.set(pathOf(item), entryOf(content, definition.version, definition.raw));
        }
    }

    async #fileEntry(item: MirrorItem): Promise<RemoteEntry | undefined> {
        try {
            const stat = await this.#remote.files().stat(item.name);
            return stat.kind === "FILE" ? { version: stat.version } : undefined;
        } catch (failure) {
            if (failure instanceof NotFoundError) {
                return undefined;
            }
            throw failure;
        }
    }

    static #hashed(content: Uint8Array | undefined): RemoteEntry | undefined {
        return content === undefined ? undefined : entryOf(content, contentVersion(content));
    }

    async #listSchemas(entries: Map<string, RemoteEntry>): Promise<void> {
        const collections = await this.#remote.listCollections();
        for (const collection of collections.filter((name) => name !== SCRIPT_RUNS_COLLECTION)) {
            const schema = await this.#remote.collection(collection).schema().get();
            const entry = ClientGateway.#hashed(schema === undefined ? undefined : bytesOf(prettyJson(schema)));
            if (entry !== undefined) {
                entries.set(pathOf({ kind: ItemKind.SCHEMA, name: SCHEMA_NAME, collection }), entry);
            }
        }
    }

    async #listFiles(entries: Map<string, RemoteEntry>): Promise<void> {
        for await (const stat of this.#remote.files().list("/", { recursive: true })) {
            if (stat.kind === "FILE") {
                entries.set(pathOf({ kind: ItemKind.FILE, name: stat.path }), { version: stat.version });
            }
        }
    }

    async #listDocuments(entries: Map<string, RemoteEntry>, documents: readonly MirrorItem[]): Promise<void> {
        for (const item of documents) {
            const entry = ClientGateway.#hashed(await this.#currentDocument(item));
            if (entry !== undefined) {
                entries.set(pathOf(item), entry);
            }
        }
    }

    async #currentDocument(item: MirrorItem): Promise<Uint8Array | undefined> {
        try {
            const found = await this.#collectionOf(item).findById(item.name);
            return found === undefined ? undefined : bytesOf(encodeDocument(found));
        } catch (failure) {
            if (failure instanceof NotFoundError && failure.rawCode === ErrorCode.COLLECTION_NOT_FOUND) {
                return undefined;
            }
            throw failure;
        }
    }

    async #currentSchema(item: MirrorItem): Promise<Uint8Array | undefined> {
        const schema = await this.#remote
            .collection(item.collection ?? "")
            .schema()
            .get();
        return schema === undefined ? undefined : bytesOf(prettyJson(schema));
    }

    async #writeShared(item: MirrorItem, source: string, base: BaseEntry | undefined): Promise<Version> {
        const listed = await this.#shared.list();
        const current = listed.find((module) => module.name === item.name);
        const scope =
            current?.allProjects === true
                ? { allProjects: true as const }
                : { projects: current?.projects ?? [this.#remote.name] };
        const saved = await this.#shared.save({
            name: item.name,
            source,
            ...scope,
            ...(current?.description === undefined ? {} : { description: current.description }),
            ...(current === undefined ? {} : { enabled: current.enabled }),
            ifVersion: Number(base?.version ?? 0),
        });
        return saved.version;
    }

    async #writeProcedure(
        item: MirrorItem,
        source: string,
        base: BaseEntry | undefined,
        info: Document | undefined,
    ): Promise<Version> {
        const current = info ?? (await this.#remote.procedures().list()).find((p) => p.name === item.name)?.raw;
        const definition: Record<string, unknown> = { name: item.name, source, ifVersion: Number(base?.version ?? 0) };
        if (typeof current?.description === "string") {
            definition.description = current.description;
        }
        if (typeof current?.enabled === "boolean") {
            definition.enabled = current.enabled;
        }
        return this.#remote.procedures().save(definition as unknown as ProcedureDefinition);
    }

    async #writeDefinition(
        kind: ItemKind,
        item: MirrorItem,
        text: string,
        base: BaseEntry | undefined,
    ): Promise<Version> {
        if (!isDefinitionKind(kind)) {
            throw new Error(`${pathOf(item)} is not a definition`);
        }
        const definition = { ...decodeDefinition(kind, item, text), ifVersion: Number(base?.version ?? 0) };
        switch (kind) {
            case ItemKind.ENTRYPOINT:
                return (await this.#remote.entrypoints().save(definition as unknown as EntrypointDefinition)).version;
            case ItemKind.MIDDLEWARE:
                return (await this.#remote.middlewares().save(definition as unknown as MiddlewareDefinition)).version;
            case ItemKind.STATIC_MOUNT:
                return (await this.#remote.staticMounts().save(definition as unknown as StaticMountDefinition)).version;
            case ItemKind.SCHEDULE:
                return this.#remote.schedules().save(definition as unknown as ScheduleDefinition);
            default:
                return (
                    await this.#remote
                        .collection(item.collection ?? "")
                        .triggers()
                        .save(definition as unknown as TriggerDefinition)
                ).version;
        }
    }

    async #writeSchema(item: MirrorItem, text: string, base: BaseEntry | undefined): Promise<Version> {
        ClientGateway.#checkUnchanged(item, base, await this.#currentSchema(item));
        await this.#remote
            .collection(item.collection ?? "")
            .schema()
            .save(decodeSchema(item, text));
        return ClientGateway.#versionAfterWrite(await this.#currentSchema(item));
    }

    async #writeDocument(item: MirrorItem, text: string, base: BaseEntry | undefined): Promise<Version> {
        ClientGateway.#checkUnchanged(item, base, await this.#currentDocument(item));
        const collection = this.#collectionOf(item);
        const document = decodeDocument(item, text);
        await (base === undefined ? collection.insert(document) : collection.save(document));
        return ClientGateway.#versionAfterWrite(await this.#currentDocument(item));
    }

    async #writeFile(item: MirrorItem, content: Uint8Array, base: BaseEntry | undefined): Promise<Version> {
        const files = this.#remote.files();
        if (content.length <= UPLOAD_THRESHOLD_BYTES) {
            return (await files.write(item.name, content, { ifVersion: String(base?.version ?? "0") })).version;
        }
        const current = await files.stat(item.name).catch((failure: unknown) => {
            if (failure instanceof NotFoundError) {
                return undefined;
            }
            throw failure;
        });
        if (current?.version !== base?.version) {
            throw new RemoteChangedError(pathOf(item));
        }
        return (await files.upload(item.name, once(content))).version;
    }

    static #checkUnchanged(item: MirrorItem, base: BaseEntry | undefined, current: Uint8Array | undefined): void {
        const currentVersion = current === undefined ? undefined : contentVersion(current);
        if (currentVersion !== base?.version) {
            throw new RemoteChangedError(pathOf(item));
        }
    }

    static #versionAfterWrite(current: Uint8Array | undefined): Version {
        return current === undefined ? "" : contentVersion(current);
    }
}
