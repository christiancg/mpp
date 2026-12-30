import { realpathSync } from "node:fs";
import { readFile } from "node:fs/promises";
import { basename, dirname, join, relative, resolve } from "node:path";
import { ItemKind, itemOf, normalizePath, pathOf } from "../layout.js";
import { sha256 } from "../state.js";
import { isUnderTests, listTestFiles, sourceHash, TESTS_FOLDER } from "../testing/test-files.js";
import { MAIN_MODULE } from "../testing/verdicts.js";
import type { Source } from "./dap-protocol.js";

export const PROCEDURE_MODULE_PREFIX = "procedures/";
export const SHARED_MODULE_PREFIX = "shared/";

export function isPlatformModule(module: string): boolean {
    return (
        module !== MAIN_MODULE &&
        !module.startsWith(PROCEDURE_MODULE_PREFIX) &&
        !module.startsWith(SHARED_MODULE_PREFIX)
    );
}
export const REMOTE_DOCUMENT_PREFIX = "mpp-remote:";

export interface RemoteProcedure {
    readonly connection: string;
    readonly project: string;
    readonly procedureName: string;
}

export function remoteProcedureOf(path: string): RemoteProcedure | undefined {
    if (!path.startsWith(REMOTE_DOCUMENT_PREFIX)) {
        return undefined;
    }
    try {
        const [, connection, project, ...rest] = path.slice(REMOTE_DOCUMENT_PREFIX.length).split("/");
        const item = itemOf(rest.join("/"));
        return connection === undefined || project === undefined || item?.kind !== ItemKind.PROCEDURE
            ? undefined
            : {
                  connection: decodeURIComponent(connection),
                  project: decodeURIComponent(project),
                  procedureName: item.name,
              };
    } catch {
        return undefined;
    }
}

export const STALE_BREAKPOINT_MESSAGE = "the local file differs from the server's version; push it first";

function onDisk(path: string): string {
    try {
        return realpathSync.native(path);
    } catch {
        const parent = dirname(path);
        return parent === path ? path : join(onDisk(parent), basename(path));
    }
}

interface Reference {
    runId: string;
    readonly module: string;
    content: string | undefined;
}

export class SourceMap {
    readonly #root: string | undefined;
    readonly #rootOnDisk: string | undefined;
    readonly #references = new Map<number, Reference>();
    readonly #byKey = new Map<string, number>();
    readonly #scripts = new Map<string, string>();
    #next = 1;

    constructor(root: string | undefined) {
        this.#root = root;
        this.#rootOnDisk = root === undefined ? undefined : onDisk(root);
    }

    procedureOf(path: string): string | undefined {
        const real = onDisk(path);
        const relativePath =
            this.#rootOnDisk === undefined
                ? `${basename(dirname(real))}/${basename(real)}`
                : normalizePath(relative(this.#rootOnDisk, real));
        const item = itemOf(relativePath);
        return item?.kind === ItemKind.PROCEDURE ? item.name : undefined;
    }

    isScriptPath(path: string): boolean {
        const real = normalizePath(onDisk(path));
        if (!real.endsWith(".js")) {
            return false;
        }
        return this.#rootOnDisk === undefined
            ? real.includes(`/${TESTS_FOLDER}/`)
            : isUnderTests(normalizePath(relative(this.#rootOnDisk, onDisk(path))));
    }

    resolve(testFile: string): string {
        return this.#root === undefined ? resolve(testFile) : resolve(this.#root, testFile);
    }

    registerScript(path: string, source: string): string {
        const hash = sourceHash(source);
        this.#scripts.set(hash, path);
        return hash;
    }

    localPathOf(procedure: string): string | undefined {
        return this.#root === undefined
            ? undefined
            : join(this.#root, pathOf({ kind: ItemKind.PROCEDURE, name: procedure }));
    }

    localPathOfModule(module: string): string | undefined {
        if (module.startsWith(PROCEDURE_MODULE_PREFIX)) {
            return this.localPathOf(module.slice(PROCEDURE_MODULE_PREFIX.length));
        }
        if (this.#root === undefined || !module.startsWith(SHARED_MODULE_PREFIX)) {
            return undefined;
        }
        return join(
            this.#root,
            pathOf({ kind: ItemKind.SHARED_MODULE, name: module.slice(SHARED_MODULE_PREFIX.length) }),
        );
    }

    async localHash(path: string): Promise<string | undefined> {
        try {
            return sha256(new Uint8Array(await readFile(path)));
        } catch {
            return undefined;
        }
    }

    async differs(path: string, serverHash: string | undefined): Promise<boolean> {
        return serverHash !== undefined && (await this.localHash(path)) !== serverHash;
    }

    async sourceOf(runId: string, module: string, sourceHash: string | undefined): Promise<Source> {
        const local =
            module === MAIN_MODULE && sourceHash !== undefined
                ? await this.#scriptPathOf(sourceHash)
                : this.localPathOfModule(module);
        if (local !== undefined && sourceHash !== undefined && (await this.localHash(local)) === sourceHash) {
            return { name: basename(local), path: local };
        }
        const reference = { name: `${module}.js`, sourceReference: this.#reference(runId, module, sourceHash) };
        return isPlatformModule(module) ? { ...reference, presentationHint: "deemphasize" } : reference;
    }

    referenceOf(sourceReference: number): Reference | undefined {
        return this.#references.get(sourceReference);
    }

    async #scriptPathOf(hash: string): Promise<string | undefined> {
        const known = this.#scripts.get(hash);
        if (known !== undefined || this.#root === undefined) {
            return known;
        }
        for (const relativePath of await listTestFiles(this.#root)) {
            const path = join(this.#root, relativePath);
            const found = await this.localHash(path);
            if (found !== undefined) {
                this.#scripts.set(found, path);
            }
        }
        return this.#scripts.get(hash);
    }

    #reference(runId: string, module: string, sourceHash: string | undefined): number {
        const key = `${module}\n${sourceHash ?? runId}`;
        const known = this.#byKey.get(key);
        if (known !== undefined) {
            const reference = this.#references.get(known);
            if (reference !== undefined && reference.content === undefined) {
                reference.runId = runId;
            }
            return known;
        }
        const id = this.#next++;
        this.#byKey.set(key, id);
        this.#references.set(id, { runId, module, content: undefined });
        return id;
    }
}
