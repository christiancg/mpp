import * as vscode from "vscode";
import { ItemKind, itemOf } from "../core/layout.js";
import { writeArgsTypes } from "../core/procedure-args.js";
import { writeResourceTypes } from "../core/resource-types.js";
import type { Mirror, Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";

export const SCRIPT_TYPES_SOURCES_GLOB =
    "**/{procedures/*.js,entrypoints/*.json,middlewares/*.json,schedules/*.json,collections/*/triggers/*.json,resources/*.json,resources/*.js}";
const DEBOUNCE_MS = 300;
const TYPESCRIPT_EXTENSION = "vscode.typescript-language-features";
const TYPESCRIPT_PLUGIN = "mpp-typescript-plugin";
const TYPED_BY: ReadonlySet<ItemKind> = new Set([
    ItemKind.PROCEDURE,
    ItemKind.ENTRYPOINT,
    ItemKind.MIDDLEWARE,
    ItemKind.SCHEDULE,
    ItemKind.TRIGGER,
    ItemKind.RESOURCE,
    ItemKind.SERVICE_SOURCE,
]);

interface TypeScriptExtension {
    getAPI(version: 0): { configurePlugin(plugin: string, configuration: object): void } | undefined;
}

export class ScriptTypes implements vscode.Disposable {
    readonly #mirrors: Mirrors;
    readonly #output: Output;
    readonly #pending = new Map<string, NodeJS.Timeout>();
    readonly #disposables: vscode.Disposable[];
    #revision = 0;

    constructor(mirrors: Mirrors, output: Output) {
        this.#mirrors = mirrors;
        this.#output = output;
        const watcher = vscode.workspace.createFileSystemWatcher(SCRIPT_TYPES_SOURCES_GLOB);
        const changed = (uri: vscode.Uri): void => {
            this.#changed(uri);
        };
        const changedFiles = (event: { readonly files: readonly vscode.Uri[] }): void => {
            event.files.forEach(changed);
        };
        this.#disposables = [
            watcher,
            watcher.onDidCreate(changed),
            watcher.onDidChange(changed),
            watcher.onDidDelete(changed),
            vscode.workspace.onDidSaveTextDocument((document) => {
                changed(document.uri);
            }),
            vscode.workspace.onDidCreateFiles(changedFiles),
            vscode.workspace.onDidDeleteFiles(changedFiles),
            vscode.workspace.onDidRenameFiles((event) => {
                event.files.forEach(({ oldUri, newUri }) => {
                    changed(oldUri);
                    changed(newUri);
                });
            }),
            mirrors.onDidChange((mirror) => {
                (mirror === undefined ? mirrors.all() : [mirror]).forEach((each) => {
                    this.#schedule(each);
                });
            }),
        ];
    }

    #changed(uri: vscode.Uri): void {
        const mirror = this.#mirrors.mirrorOf(uri);
        const kind = mirror === undefined ? undefined : itemOf(this.#mirrors.relativePath(mirror, uri))?.kind;
        if (mirror !== undefined && kind !== undefined && TYPED_BY.has(kind)) {
            this.#schedule(mirror);
        }
    }

    #schedule(mirror: Mirror): void {
        clearTimeout(this.#pending.get(mirror.root));
        const timer = setTimeout(() => {
            this.#pending.delete(mirror.root);
            this.#write(mirror).catch((failure: unknown) => {
                this.#output.fail("Typing scripts", failure);
            });
        }, DEBOUNCE_MS);
        this.#pending.set(mirror.root, timer);
    }

    async #write(mirror: Mirror): Promise<void> {
        await Promise.all([writeArgsTypes(mirror.root), writeResourceTypes(mirror.root)]);
        const typescript = vscode.extensions.getExtension<TypeScriptExtension>(TYPESCRIPT_EXTENSION);
        if (typescript?.isActive === true) {
            this.#revision += 1;
            typescript.exports.getAPI(0)?.configurePlugin(TYPESCRIPT_PLUGIN, { revision: this.#revision });
        }
    }

    dispose(): void {
        this.#pending.forEach((timer) => {
            clearTimeout(timer);
        });
        this.#pending.clear();
        this.#disposables.forEach((disposable) => {
            disposable.dispose();
        });
    }
}
