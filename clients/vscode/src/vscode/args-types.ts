import * as vscode from "vscode";
import { writeArgsTypes } from "../core/procedure-args.js";
import type { Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";

export const ARGS_SOURCES_GLOB =
    "**/{procedures/*.js,entrypoints/*.json,middlewares/*.json,schedules/*.json,collections/*/triggers/*.json}";
const DEBOUNCE_MS = 300;

export class ArgsTypes implements vscode.Disposable {
    readonly #mirrors: Mirrors;
    readonly #pending = new Map<string, NodeJS.Timeout>();
    readonly #disposables: vscode.Disposable[];

    constructor(mirrors: Mirrors, output: Output) {
        this.#mirrors = mirrors;
        const watcher = vscode.workspace.createFileSystemWatcher(ARGS_SOURCES_GLOB);
        const schedule = (uri: vscode.Uri): void => {
            this.#schedule(uri, output);
        };
        this.#disposables = [
            watcher,
            watcher.onDidCreate(schedule),
            watcher.onDidChange(schedule),
            watcher.onDidDelete(schedule),
        ];
    }

    #schedule(uri: vscode.Uri, output: Output): void {
        const mirror = this.#mirrors.mirrorOf(uri);
        if (mirror === undefined) {
            return;
        }
        clearTimeout(this.#pending.get(mirror.root));
        const timer = setTimeout(() => {
            this.#pending.delete(mirror.root);
            writeArgsTypes(mirror.root).catch((failure: unknown) => {
                output.fail("Typing procedure args", failure);
            });
        }, DEBOUNCE_MS);
        this.#pending.set(mirror.root, timer);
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
