import {
    ConflictError,
    ForbiddenError,
    NotFoundError,
    type Document,
    type FileInfo,
    type ProcedureListOptions,
    type Project,
    type ScheduleListOptions,
    type SharedModules,
} from "mpp-client";
import { FakeResources } from "./fake-resources.js";

interface Versioned {
    version: number;
    raw: Document;
}

class Definitions {
    readonly rows = new Map<string, Versioned>();
    forbidden = false;
    readonly saved: Document[] = [];

    constructor(readonly extra: (name: string) => Document = () => ({})) {}

    put(name: string, raw: Document, version = 1): void {
        this.rows.set(name, { version, raw: { ...raw, name, version, ...this.extra(name) } });
    }

    list(): Promise<{ name: string; version: number; collection?: string; raw: Document; source?: string }[]> {
        if (this.forbidden) {
            return Promise.reject(new ForbiddenError("not allowed", { rawCode: "403-1" }));
        }
        return Promise.resolve(
            [...this.rows.entries()].map(([name, row]) => ({
                name,
                version: row.version,
                raw: row.raw,
                ...(typeof row.raw.collection === "string" ? { collection: row.raw.collection } : {}),
                ...(typeof row.raw.source === "string" ? { source: row.raw.source } : {}),
            })),
        );
    }

    save(definition: Record<string, unknown>): number {
        const name = String(definition.name);
        const current = this.rows.get(name);
        const expected = definition.ifVersion;
        if (typeof expected === "number" && expected !== (current?.version ?? 0)) {
            throw new ConflictError("modified by someone else", { rawCode: "409-8" });
        }
        const version = (current?.version ?? 0) + 1;
        const stored: Record<string, unknown> = { ...definition };
        delete stored.ifVersion;
        this.saved.push(definition as Document);
        this.rows.set(name, { version, raw: { ...(stored as Document), version } });
        return version;
    }

    delete(name: string): Promise<void> {
        this.rows.delete(name);
        return Promise.resolve();
    }
}

interface StoredFile {
    content: Uint8Array;
    version: string;
}

export class FakeProject {
    readonly name: string;
    readonly procedures$ = new Definitions();
    readonly entrypoints$ = new Definitions();
    readonly middlewares$ = new Definitions();
    readonly staticMounts$ = new Definitions();
    readonly schedules$ = new Definitions();
    readonly triggers$ = new Definitions();
    readonly shared$ = new Definitions();
    readonly resources$ = new FakeResources();
    readonly schemas = new Map<string, Document>();
    readonly indexes = new Map<string, string[]>();
    readonly uniqueIndexes = new Set<string>();
    readonly textIndexes = new Map<string, string[]>();
    readonly documents = new Map<string, Map<string, Document>>();
    readonly files$ = new Map<string, StoredFile>();
    readonly collections = new Set<string>();
    readonly calls: string[] = [];
    schemasForbidden = false;
    sharedSourceHidden = false;
    failNextWrite: Error | undefined;
    failCollectionCreate: Error | undefined;
    #fileClock = 100;

    constructor(name = "shop") {
        this.name = name;
    }

    asProject(): Project {
        return this as unknown as Project;
    }

    asSharedModules(): SharedModules {
        const store = this.shared$;
        const sharedWith = (raw: Document, project: string | undefined): boolean =>
            project === undefined ||
            raw.allProjects === true ||
            (Array.isArray(raw.projects) && raw.projects.includes(project));
        return {
            list: async (options: { project?: string; includeSource?: boolean } = {}) => {
                this.calls.push(`LIST_SHARED_MODULES ${options.project ?? "*"} ${String(options.includeSource)}`);
                if (options.includeSource === true && this.sharedSourceHidden) {
                    throw new ForbiddenError("reading the source needs MANAGE", { rawCode: "403-6" });
                }
                const rows = await store.list();
                return rows
                    .filter((row) => sharedWith(row.raw, options.project))
                    .map((row) => ({
                        ...row,
                        enabled: row.raw.enabled !== false,
                        allProjects: row.raw.allProjects === true,
                        projects: Array.isArray(row.raw.projects) ? row.raw.projects : [],
                        description: typeof row.raw.description === "string" ? row.raw.description : undefined,
                        source: options.includeSource === true ? row.source : undefined,
                    }));
            },
            save: (definition: Record<string, unknown>) => {
                this.calls.push(`SAVE_SHARED_MODULE ${String(definition.name)}`);
                return Promise.resolve({ version: store.save(definition) });
            },
            delete: (name: string) => {
                this.calls.push(`DELETE_SHARED_MODULE ${name}`);
                return store.delete(name);
            },
        } as unknown as SharedModules;
    }

    putFile(path: string, text: string): string {
        this.#fileClock += 1;
        const version = String(this.#fileClock);
        this.files$.set(path, { content: new TextEncoder().encode(text), version });
        return version;
    }

    procedures(): unknown {
        const store = this.procedures$;
        return {
            list: async ({ includeSource = false }: ProcedureListOptions = {}) => {
                this.calls.push(`LIST_PROCEDURES ${String(includeSource)}`);
                const rows = await store.list();
                return rows.map((row) => ({
                    ...row,
                    enabled: row.raw.enabled !== false,
                    description: row.raw.description,
                    source: includeSource ? row.source : undefined,
                }));
            },
            save: (definition: Record<string, unknown>) => this.#write(() => store.save(definition)),
            delete: (name: string) => store.delete(name),
        };
    }

    entrypoints(): unknown {
        return this.#definitions(this.entrypoints$);
    }

    resources(): unknown {
        return this.resources$;
    }

    middlewares(): unknown {
        return this.#definitions(this.middlewares$);
    }

    staticMounts(): unknown {
        return this.#definitions(this.staticMounts$);
    }

    schedules(): unknown {
        const store = this.schedules$;
        return {
            list: async ({ includeArgs = false }: ScheduleListOptions = {}) =>
                (await store.list()).map((row) =>
                    includeArgs ? row : { ...row, raw: { ...row.raw, args: undefined } },
                ),
            save: (definition: Record<string, unknown>) => this.#write(() => store.save(definition)),
            delete: (name: string) => store.delete(name),
        };
    }

    listTriggers(): unknown {
        return this.triggers$.list();
    }

    stats(): Promise<Document> {
        this.calls.push("GET_PROJECT_STATS");
        const collections = [...this.collections].sort().map((name) => ({
            name,
            indexCount: this.indexes.get(name)?.length ?? 0,
            indexes: this.indexes.get(name) ?? [],
            uniqueIndexes: (this.indexes.get(name) ?? []).filter((field) => this.uniqueIndexes.has(`${name} ${field}`)),
            textIndexes: this.textIndexes.get(name) ?? [],
        }));
        return Promise.resolve({
            projects: [
                { name: "other", collections: [{ name: "orders", indexes: ["elsewhere"] }] },
                { name: this.name, collections },
            ],
        });
    }

    listCollections(): Promise<string[]> {
        if (this.schemasForbidden) {
            return Promise.reject(new ForbiddenError("not allowed", { rawCode: "403-1" }));
        }
        return Promise.resolve([...this.collections].sort());
    }

    collection(collection: string): unknown {
        const documents = this.documents.get(collection) ?? new Map<string, Document>();
        this.documents.set(collection, documents);
        const triggers = this.triggers$;
        const write = <V>(action: () => V): Promise<V> =>
            this.#write(() => {
                if (!this.collections.has(collection)) {
                    throw new NotFoundError(`Collection '${collection}' not found`, { rawCode: "404-4" });
                }
                return action();
            });
        return {
            create: () => {
                this.calls.push(`CREATE_COLLECTION ${collection}`);
                const failure = this.failCollectionCreate;
                if (failure !== undefined) {
                    return Promise.reject(failure);
                }
                this.collections.add(collection);
                return Promise.resolve();
            },
            triggers: () => ({
                list: async () => (await triggers.list()).filter((row) => row.raw.collection === collection),
                save: (definition: Record<string, unknown>) =>
                    write(() => ({ version: triggers.save({ ...definition, collection }), definer: "admin" })),
                delete: (name: string) => triggers.delete(name),
            }),
            schema: () => ({
                get: () => Promise.resolve(this.schemas.get(collection)),
                save: (schema: Document) =>
                    write(() => {
                        this.schemas.set(collection, schema);
                        return [];
                    }),
                delete: () => Promise.resolve(void this.schemas.delete(collection)),
            }),
            indexes: () => ({
                create: (...fields: string[]) =>
                    write(() => {
                        this.calls.push(`CREATE_INDEX ${collection} ${fields.join(",")}`);
                        this.indexes.set(collection, [...(this.indexes.get(collection) ?? []), ...fields]);
                    }),
                createUnique: (field: string) =>
                    write(() => {
                        this.calls.push(`CREATE_UNIQUE_INDEX ${collection} ${field}`);
                        const held = this.indexes.get(collection) ?? [];
                        this.indexes.set(collection, held.includes(field) ? held : [...held, field]);
                        this.uniqueIndexes.add(`${collection} ${field}`);
                    }),
                createText: (field: string) =>
                    write(() => {
                        this.calls.push(`CREATE_TEXT_INDEX ${collection} ${field}`);
                        const held = this.textIndexes.get(collection) ?? [];
                        this.textIndexes.set(collection, held.includes(field) ? held : [...held, field]);
                    }),
                dropText: (field: string) =>
                    write(() => {
                        this.calls.push(`DROP_TEXT_INDEX ${collection} ${field}`);
                        this.textIndexes.set(
                            collection,
                            (this.textIndexes.get(collection) ?? []).filter((indexed) => indexed !== field),
                        );
                    }),
                drop: (field: string) =>
                    write(() => {
                        this.uniqueIndexes.delete(`${collection} ${field}`);
                        this.calls.push(`DROP_INDEX ${collection} ${field}`);
                        this.indexes.set(
                            collection,
                            (this.indexes.get(collection) ?? []).filter((indexed) => indexed !== field),
                        );
                    }),
            }),
            findById: (id: string) =>
                this.collections.has(collection) || documents.size > 0
                    ? Promise.resolve(documents.get(id))
                    : Promise.reject(new NotFoundError("Collection not found", { rawCode: "404-11" })),
            insert: (document: Document) =>
                write(() => {
                    const id = document._id as string;
                    if (documents.has(id)) {
                        throw new ConflictError("exists", { rawCode: "409-18" });
                    }
                    documents.set(id, document);
                    return { id, inserted: true };
                }),
            save: (document: Document) =>
                write(() => {
                    documents.set(document._id as string, document);
                    return { id: document._id, inserted: false };
                }),
            delete: (id: string) => Promise.resolve(void documents.delete(id)),
        };
    }

    files(): unknown {
        const files = this.files$;
        const statOf = (path: string, file: StoredFile): FileInfo => ({
            path,
            kind: "FILE",
            sizeBytes: file.content.length,
            version: file.version,
            updatedAt: 1,
        });
        return {
            list: async function* (folder: string, options: { recursive?: boolean } = {}) {
                await Promise.resolve();
                const seen = new Set<string>();
                for (const [path, file] of [...files.entries()].sort()) {
                    const relative = path.slice(folder === "/" ? 1 : folder.length + 1);
                    if (!path.startsWith(folder === "/" ? "/" : `${folder}/`)) {
                        continue;
                    }
                    const [head, ...rest] = relative.split("/");
                    if (rest.length > 0 && options.recursive !== true) {
                        const directory = `${folder === "/" ? "" : folder}/${head ?? ""}`;
                        if (!seen.has(directory)) {
                            seen.add(directory);
                            yield {
                                path: directory,
                                kind: "DIRECTORY",
                                sizeBytes: 0,
                                version: "1",
                                updatedAt: 1,
                            } as FileInfo;
                        }
                        continue;
                    }
                    if (rest.length > 0) {
                        yield {
                            path: path.slice(0, path.lastIndexOf("/")),
                            kind: "DIRECTORY",
                            sizeBytes: 0,
                            version: "1",
                            updatedAt: 1,
                        } as FileInfo;
                    }
                    yield statOf(path, file);
                }
            },
            read: (path: string) => {
                const file = files.get(path);
                return file === undefined
                    ? Promise.reject(new NotFoundError("no file", { rawCode: "404-13" }))
                    : Promise.resolve(file.content);
            },
            stat: (path: string) => {
                const file = files.get(path);
                return file === undefined
                    ? Promise.reject(new NotFoundError("no file", { rawCode: "404-13" }))
                    : Promise.resolve(statOf(path, file));
            },
            write: (path: string, content: Uint8Array, options: { ifVersion?: string }) =>
                this.#write(() => {
                    const current = files.get(path)?.version ?? "0";
                    if (options.ifVersion !== undefined && options.ifVersion !== current) {
                        throw new ConflictError("changed", { rawCode: "409-23" });
                    }
                    const version = this.putFile(path, new TextDecoder().decode(content));
                    return { path, version, size: content.length };
                }),
            upload: async (path: string, source: AsyncIterable<Uint8Array>) => {
                const chunks: Uint8Array[] = [];
                for await (const chunk of source) {
                    chunks.push(chunk);
                }
                this.calls.push(`UPLOAD ${path}`);
                const version = this.putFile(path, new TextDecoder().decode(Buffer.concat(chunks)));
                return { path, version, sizeBytes: 0 };
            },
            delete: (path: string) => Promise.resolve(Number(files.delete(path))),
        };
    }

    #definitions(store: Definitions): unknown {
        return {
            list: () => store.list(),
            save: (definition: Record<string, unknown>) =>
                this.#write(() => ({ version: store.save(definition), procedureVersion: 0 })),
            delete: (name: string) => store.delete(name),
        };
    }

    #write<V>(action: () => V): Promise<V> {
        const failure = this.failNextWrite;
        if (failure !== undefined) {
            this.failNextWrite = undefined;
            return Promise.reject(failure);
        }
        try {
            return Promise.resolve(action());
        } catch (thrown) {
            return Promise.reject(thrown instanceof Error ? thrown : new Error(String(thrown)));
        }
    }
}
