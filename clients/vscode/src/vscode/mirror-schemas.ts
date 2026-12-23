import { isDeepStrictEqual } from "node:util";
import * as vscode from "vscode";
import { STATE_FOLDER } from "../core/layout.js";
import {
    rootsIn,
    SCHEMA_SCHEME,
    schemaContentOf,
    targetOfSchemaUrl,
    withAssociations,
} from "../core/schema-settings.js";
import { SerialQueue } from "../core/serial-queue.js";
import type { Mirrors } from "./mirrors.js";

const JSON_SECTION = "json";
const SCHEMAS_KEY = "schemas";
const STATE_FILE = "state.json";

async function isMirrorRoot(root: string): Promise<boolean> {
    try {
        await vscode.workspace.fs.stat(
            vscode.Uri.from({ scheme: "file", path: `${root}/${STATE_FOLDER}/${STATE_FILE}` }),
        );
        return true;
    } catch {
        return false;
    }
}

export class MirrorSchemas implements vscode.TextDocumentContentProvider, vscode.Disposable {
    readonly #mirrors: Mirrors;
    readonly #queue = new SerialQueue();
    readonly #registrations: vscode.Disposable[];

    constructor(mirrors: Mirrors) {
        this.#mirrors = mirrors;
        this.#registrations = [
            vscode.workspace.registerTextDocumentContentProvider(SCHEMA_SCHEME, this),
            mirrors.onDidChange(() => void this.update()),
        ];
    }

    provideTextDocumentContent(uri: vscode.Uri): string {
        const target = targetOfSchemaUrl(uri.toString(true));
        return target === undefined ? "" : JSON.stringify(schemaContentOf(target));
    }

    update(): Promise<void> {
        return this.#queue.run(SCHEMAS_KEY, () => this.#apply());
    }

    async #apply(): Promise<void> {
        const settings = vscode.workspace.getConfiguration(JSON_SECTION);
        const current = settings.inspect<unknown[]>(SCHEMAS_KEY)?.globalValue ?? [];
        const open = this.#mirrors.all().map((mirror) => vscode.Uri.file(mirror.root).path);
        const remembered = await Promise.all(
            rootsIn(current).map(async (root) => ((await isMirrorRoot(root)) ? root : undefined)),
        );
        const roots = [...open, ...remembered.filter((root): root is string => root !== undefined)];
        const wanted = withAssociations(current, roots);
        if (!isDeepStrictEqual(wanted, current)) {
            await settings.update(
                SCHEMAS_KEY,
                wanted.length === 0 ? undefined : wanted,
                vscode.ConfigurationTarget.Global,
            );
        }
    }

    dispose(): void {
        this.#registrations.forEach((registration) => {
            registration.dispose();
        });
    }
}
