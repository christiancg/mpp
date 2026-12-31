import * as vscode from "vscode";
import { ItemKind, itemOf } from "../core/layout.js";
import type { Mirrors } from "./mirrors.js";

const LENSES: Readonly<Partial<Record<ItemKind, { title: string; command: string }>>> = {
    procedure: { title: "$(play) Call...", command: "mpp.callProcedure" },
    entrypoint: { title: "$(globe) Send Request...", command: "mpp.sendRequest" },
    staticMount: { title: "$(link-external) Open in Browser", command: "mpp.openStaticMount" },
    trigger: { title: "$(beaker) Test...", command: "mpp.testTrigger" },
};

export const LENS_SELECTOR: vscode.DocumentSelector = [
    { scheme: "file", pattern: "**/procedures/*.js" },
    { scheme: "file", pattern: "**/entrypoints/*.json" },
    { scheme: "file", pattern: "**/mounts/*.json" },
    { scheme: "file", pattern: "**/collections/*/triggers/*.json" },
];

export class MirrorLenses implements vscode.CodeLensProvider {
    readonly #mirrors: Mirrors;
    readonly #changed = new vscode.EventEmitter<void>();
    readonly onDidChangeCodeLenses = this.#changed.event;

    constructor(mirrors: Mirrors) {
        this.#mirrors = mirrors;
        mirrors.onDidChange(() => {
            this.#changed.fire();
        });
    }

    provideCodeLenses(document: vscode.TextDocument): vscode.CodeLens[] {
        const mirror = this.#mirrors.mirrorOf(document.uri);
        const item = mirror === undefined ? undefined : itemOf(this.#mirrors.relativePath(mirror, document.uri));
        const lens = item === undefined ? undefined : LENSES[item.kind];
        if (lens === undefined) {
            return [];
        }
        const top = new vscode.Range(0, 0, 0, 0);
        const compare = {
            title: "$(diff) Compare with Server",
            command: "mpp.compareWithServer",
            arguments: [document.uri],
        };
        return [
            new vscode.CodeLens(top, { title: lens.title, command: lens.command, arguments: [document.uri] }),
            new vscode.CodeLens(top, compare),
        ];
    }
}
