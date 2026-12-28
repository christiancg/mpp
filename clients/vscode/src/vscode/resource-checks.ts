import * as vscode from "vscode";
import { ItemKind, itemOf } from "../core/layout.js";
import { type KnownResource, ResourceProblemCode, resourceProblems } from "../core/resource-checks.js";
import { resourceReferences } from "../core/resource-references.js";
import { resourceEntriesIn } from "../core/resource-types.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirror, Mirrors } from "./mirrors.js";

const RESOURCE_CHECKS_SELECTOR: vscode.DocumentSelector = [{ scheme: "file", pattern: "**/*.js" }];
const CHECKED: ReadonlySet<ItemKind> = new Set([ItemKind.PROCEDURE, ItemKind.SERVICE_SOURCE]);
const DEBOUNCE_MS = 500;
const DIAGNOSTIC_SOURCE = "mpp";

type ServerResources = ReadonlyMap<string, KnownResource>;

export class ResourceChecks implements vscode.Disposable, vscode.CodeActionProvider {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #collection = vscode.languages.createDiagnosticCollection("mpp-resources");
    readonly #server = new Map<string, Promise<ServerResources | undefined>>();
    readonly #pending = new Map<string, NodeJS.Timeout>();
    readonly #disposables: vscode.Disposable[];

    constructor(connections: ConnectionStore, mirrors: Mirrors) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#disposables = [
            vscode.workspace.onDidOpenTextDocument((document) => {
                this.#schedule(document);
            }),
            vscode.workspace.onDidChangeTextDocument((event) => {
                this.#schedule(event.document);
            }),
            vscode.workspace.onDidSaveTextDocument((document) => {
                this.#forgetServerOf(document.uri);
                this.#recheckAll();
            }),
            vscode.workspace.onDidCloseTextDocument((document) => {
                this.#collection.delete(document.uri);
            }),
            mirrors.onDidChange(() => {
                this.#server.clear();
                this.#recheckAll();
            }),
            connections.onDidChange(() => {
                this.#server.clear();
                this.#recheckAll();
            }),
            connections.onDidOpen((connection) => {
                this.#recheckConnection(connection);
            }),
        ];
        this.#recheckAll();
    }

    static register(connections: ConnectionStore, mirrors: Mirrors): { dispose(): unknown }[] {
        const checks = new ResourceChecks(connections, mirrors);
        return [
            checks,
            vscode.languages.registerCodeActionsProvider(RESOURCE_CHECKS_SELECTOR, checks, {
                providedCodeActionKinds: [vscode.CodeActionKind.QuickFix],
            }),
        ];
    }

    provideCodeActions(
        document: vscode.TextDocument,
        _range: vscode.Range,
        context: vscode.CodeActionContext,
    ): vscode.CodeAction[] {
        const mirror = this.#mirrors.mirrorOf(document.uri);
        const notPulled = context.diagnostics.filter(
            (diagnostic) => diagnostic.code === ResourceProblemCode.NOT_PULLED,
        );
        if (mirror === undefined || notPulled.length === 0) {
            return [];
        }
        const action = new vscode.CodeAction(
            `Pull ${mirror.state.project} to type its resources`,
            vscode.CodeActionKind.QuickFix,
        );
        action.diagnostics = notPulled;
        action.isPreferred = true;
        action.command = { title: action.title, command: "mpp.pull", arguments: [vscode.Uri.file(mirror.root)] };
        return [action];
    }

    async check(document: vscode.TextDocument): Promise<void> {
        const mirror = this.#mirrors.mirrorOf(document.uri);
        const kind = mirror === undefined ? undefined : itemOf(this.#mirrors.relativePath(mirror, document.uri))?.kind;
        const references = resourceReferences(document.getText());
        if (mirror === undefined || kind === undefined || !CHECKED.has(kind) || references.length === 0) {
            this.#collection.delete(document.uri);
            return;
        }
        const mirrored = new Map((await resourceEntriesIn(mirror.root)).map((entry) => [entry.name, entry.kind]));
        const unknown = references.some((reference) => !mirrored.has(reference.name));
        const server = unknown ? await this.#serverResources(mirror) : undefined;
        const problems = resourceProblems(references, mirrored, server, mirror.state.project);
        this.#collection.set(
            document.uri,
            problems.map(({ reference, code, message }) => {
                const range = new vscode.Range(
                    document.positionAt(reference.start),
                    document.positionAt(reference.end),
                );
                const severity =
                    code === ResourceProblemCode.NOT_PULLED
                        ? vscode.DiagnosticSeverity.Information
                        : vscode.DiagnosticSeverity.Warning;
                const diagnostic = new vscode.Diagnostic(range, message, severity);
                diagnostic.code = code;
                diagnostic.source = DIAGNOSTIC_SOURCE;
                return diagnostic;
            }),
        );
    }

    #serverResources(mirror: Mirror): Promise<ServerResources | undefined> {
        const { connection, project } = mirror.state;
        if (!this.#connections.isOpen(connection)) {
            return Promise.resolve(undefined);
        }
        const cached = this.#server.get(mirror.root);
        if (cached !== undefined) {
            return cached;
        }
        const listing = this.#connections
            .use(connection, (client) => client.project(project).resources().list())
            .then(
                (resources): ServerResources =>
                    new Map(
                        resources.map((resource) => [
                            resource.name,
                            { kind: resource.kind, enabled: resource.enabled },
                        ]),
                    ),
            )
            .catch(() => {
                this.#server.delete(mirror.root);
                return undefined;
            });
        this.#server.set(mirror.root, listing);
        return listing;
    }

    #forgetServerOf(uri: vscode.Uri): void {
        const mirror = this.#mirrors.mirrorOf(uri);
        if (mirror !== undefined) {
            this.#server.delete(mirror.root);
        }
    }

    #recheckConnection(connection: string): void {
        vscode.workspace.textDocuments
            .filter((document) => this.#mirrors.mirrorOf(document.uri)?.state.connection === connection)
            .forEach((document) => {
                this.#schedule(document);
            });
    }

    #recheckAll(): void {
        vscode.workspace.textDocuments.forEach((document) => {
            this.#schedule(document);
        });
    }

    #schedule(document: vscode.TextDocument): void {
        if (document.uri.scheme !== "file" || !document.uri.path.endsWith(".js")) {
            return;
        }
        const key = document.uri.toString();
        clearTimeout(this.#pending.get(key));
        this.#pending.set(
            key,
            setTimeout(() => {
                this.#pending.delete(key);
                void this.check(document);
            }, DEBOUNCE_MS),
        );
    }

    dispose(): void {
        this.#pending.forEach((timer) => {
            clearTimeout(timer);
        });
        this.#pending.clear();
        this.#collection.dispose();
        this.#disposables.forEach((disposable) => {
            disposable.dispose();
        });
    }
}
