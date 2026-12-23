import * as vscode from "vscode";
import {
    addEdit,
    type Grant,
    listField,
    type ListLocation,
    listsIn,
    missingValues,
    removeEdit,
    type TextEdit,
} from "../core/json-lists.js";
import type { GuidedKind } from "../core/json-schemas.js";
import { itemOf } from "../core/layout.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirrors } from "./mirrors.js";
import { permissionTargetOf, USER_SCHEME } from "./permission-documents.js";

export const ADD_LIST_VALUE = "mpp.addListValue";
export const REMOVE_LIST_VALUE = "mpp.removeListValue";

export const LIST_LENS_SELECTOR: vscode.DocumentSelector = [
    { scheme: "file", pattern: "**/collections/*/triggers/*.json" },
    { scheme: "file", pattern: "**/middlewares/*.json" },
    { scheme: USER_SCHEME },
];

const LISTED_KINDS: ReadonlySet<string> = new Set<GuidedKind>(["trigger", "middleware"]);

function rangeAt(document: vscode.TextDocument, offset: number): vscode.Range {
    const line = document.positionAt(offset).line;
    return new vscode.Range(line, 0, line, 0);
}

export class ListLenses implements vscode.CodeLensProvider {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #changed = new vscode.EventEmitter<void>();
    readonly onDidChangeCodeLenses = this.#changed.event;

    constructor(connections: ConnectionStore, mirrors: Mirrors) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        mirrors.onDidChange(() => {
            this.#changed.fire();
        });
    }

    provideCodeLenses(document: vscode.TextDocument): vscode.CodeLens[] {
        const kind = this.#kindOf(document.uri);
        if (kind === undefined) {
            return [];
        }
        return listsIn(kind, document.getText()).flatMap((location) => {
            const { field } = location;
            const removes = location.entries.map(
                (entry) =>
                    new vscode.CodeLens(rangeAt(document, entry.offset), {
                        title: `$(remove) Remove ${entry.value}`,
                        command: REMOVE_LIST_VALUE,
                        arguments: [document.uri, field.id, entry.value],
                    }),
            );
            const full = field.shape === "array" && missingValues(location).length === 0;
            const add = new vscode.CodeLens(rangeAt(document, location.keyOffset), {
                title: `$(add) Add ${field.label}`,
                command: ADD_LIST_VALUE,
                arguments: [document.uri, field.id],
            });
            return full ? removes : [add, ...removes];
        });
    }

    async addValue(uri: vscode.Uri, fieldId: string): Promise<void> {
        const found = await this.#locate(uri, fieldId);
        if (found === undefined) {
            return;
        }
        const { document, location } = found;
        const entry =
            location.field.shape === "array"
                ? await vscode.window.showQuickPick(missingValues(location), {
                      placeHolder: `Which ${location.field.label}?`,
                  })
                : await this.#pickGrant(uri, location);
        if (entry !== undefined) {
            await this.#apply(document, addEdit(document.getText(), location, entry));
        }
    }

    async removeValue(uri: vscode.Uri, fieldId: string, value: string): Promise<void> {
        const found = await this.#locate(uri, fieldId);
        if (found !== undefined) {
            await this.#apply(found.document, removeEdit(found.document.getText(), found.location, value));
        }
    }

    #kindOf(uri: vscode.Uri): GuidedKind | undefined {
        if (uri.scheme === USER_SCHEME) {
            return "permissions";
        }
        const mirror = this.#mirrors.mirrorOf(uri);
        const kind = mirror === undefined ? undefined : itemOf(this.#mirrors.relativePath(mirror, uri))?.kind;
        return kind !== undefined && LISTED_KINDS.has(kind) ? (kind as GuidedKind) : undefined;
    }

    async #locate(
        uri: vscode.Uri,
        fieldId: string,
    ): Promise<{ document: vscode.TextDocument; location: ListLocation } | undefined> {
        const field = listField(fieldId);
        const kind = this.#kindOf(uri);
        if (field === undefined || kind !== field.kind) {
            return undefined;
        }
        const document = await vscode.workspace.openTextDocument(uri);
        const location = listsIn(kind, document.getText()).find((candidate) => candidate.field.id === fieldId);
        return location === undefined ? undefined : { document, location };
    }

    async #pickGrant(uri: vscode.Uri, location: ListLocation): Promise<Grant | undefined> {
        const key = await this.#pickKey(permissionTargetOf(uri).connection, location);
        if (key === undefined) {
            return undefined;
        }
        const level = await vscode.window.showQuickPick([...location.field.values], {
            placeHolder: `Which grant on ${key}?`,
        });
        return level === undefined ? undefined : { key, level };
    }

    async #pickKey(connection: string, location: ListLocation): Promise<string | undefined> {
        const { field } = location;
        const present = new Set(location.entries.map((entry) => entry.value));
        const projects = await this.#connections.use(connection, (client) => client.listProjects());
        if (field.keys !== "projectCollection") {
            return this.#pickFrom(
                projects.filter((project) => !present.has(project)),
                "Which project?",
                `Every project already has a ${field.label}.`,
            );
        }
        const project = await vscode.window.showQuickPick(projects, { placeHolder: "Which project?" });
        if (project === undefined) {
            return undefined;
        }
        const collections = await this.#connections.use(connection, (client) =>
            client.project(project).listCollections(),
        );
        const collection = await this.#pickFrom(
            collections.filter((name) => !present.has(`${project}|${name}`)),
            `Which collection of ${project}?`,
            `${project} has no collection left to grant.`,
        );
        return collection === undefined ? undefined : `${project}|${collection}`;
    }

    async #pickFrom(choices: string[], placeHolder: string, nothingLeft: string): Promise<string | undefined> {
        if (choices.length === 0) {
            void vscode.window.showInformationMessage(nothingLeft);
            return undefined;
        }
        return vscode.window.showQuickPick(choices, { placeHolder });
    }

    async #apply(document: vscode.TextDocument, edits: readonly TextEdit[]): Promise<void> {
        const edit = new vscode.WorkspaceEdit();
        for (const change of edits) {
            const range = new vscode.Range(
                document.positionAt(change.offset),
                document.positionAt(change.offset + change.length),
            );
            edit.replace(document.uri, range, change.content);
        }
        await vscode.workspace.applyEdit(edit);
    }
}
