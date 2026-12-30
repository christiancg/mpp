import { dirname } from "node:path";
import * as vscode from "vscode";
import { directoriesIn } from "../core/local.js";
import type { Mirrors } from "./mirrors.js";

export const MIRROR_DIRECTORIES_CONTEXT = "mpp.mirrorDirectories";
const DELAY_MS = 200;

export class MirrorDirectories implements vscode.Disposable {
    readonly #mirrors: Mirrors;
    readonly #disposables: vscode.Disposable[];
    #known: ReadonlySet<string> = new Set();
    #scan: Promise<void> = Promise.resolve();
    #timer: NodeJS.Timeout | undefined;

    constructor(mirrors: Mirrors) {
        this.#mirrors = mirrors;
        const watcher = vscode.workspace.createFileSystemWatcher("**/*", false, true, false);
        this.#disposables = [
            watcher,
            watcher.onDidCreate((uri) => {
                this.#created(uri);
            }),
            watcher.onDidDelete((uri) => {
                if (this.#known.has(uri.fsPath)) {
                    this.#schedule();
                }
            }),
            mirrors.onDidChange(() => {
                this.#schedule();
            }),
        ];
    }

    known(): ReadonlySet<string> {
        return this.#known;
    }

    refresh(): Promise<void> {
        this.#scan = this.#scan.then(() => this.#read());
        return this.#scan;
    }

    dispose(): void {
        clearTimeout(this.#timer);
        this.#disposables.forEach((disposable) => {
            disposable.dispose();
        });
    }

    #created(uri: vscode.Uri): void {
        if (this.#mirrors.mirrorOf(uri) === undefined) {
            return;
        }
        if (!this.#known.has(dirname(uri.fsPath))) {
            this.#schedule();
            return;
        }
        vscode.workspace.fs.stat(uri).then(
            (stat) => {
                if ((stat.type & vscode.FileType.Directory) !== 0) {
                    this.#schedule();
                }
            },
            () => undefined,
        );
    }

    #schedule(): void {
        this.#timer ??= setTimeout(() => {
            this.#timer = undefined;
            void this.refresh();
        }, DELAY_MS);
    }

    async #read(): Promise<void> {
        const found = await Promise.all(this.#mirrors.all().map((mirror) => directoriesIn(mirror.root)));
        this.#known = new Set(found.flat().map((directory) => vscode.Uri.file(directory).fsPath));
        await vscode.commands.executeCommand("setContext", MIRROR_DIRECTORIES_CONTEXT, [...this.#known]);
    }
}
