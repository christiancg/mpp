import { sep } from "node:path";
import * as vscode from "vscode";
import { itemOf } from "../core/layout.js";
import type { Entry } from "../core/plans.js";
import type { PushOutcome, PushResult } from "../core/sync.js";
import type { Mirror, Mirrors, PullReport } from "./mirrors.js";
import type { Output } from "./output.js";
import { remoteUri, type RemoteDocuments } from "./remote-documents.js";

const COMPARE = "Compare";
const OVERWRITE = "Overwrite Server";
const TAKE_SERVER = "Take Server Version";

export class Feedback implements vscode.Disposable {
    readonly #mirrors: Mirrors;
    readonly #output: Output;
    readonly #remote: RemoteDocuments;
    readonly #status = vscode.window.createStatusBarItem(vscode.StatusBarAlignment.Left, 50);
    readonly #diagnostics = vscode.languages.createDiagnosticCollection("mpp");
    readonly #serverChanged = new vscode.EventEmitter<Mirror>();
    readonly onDidChangeServer = this.#serverChanged.event;
    readonly #deletions = vscode.workspace.createFileSystemWatcher("**/*", true, true, false);

    constructor(mirrors: Mirrors, output: Output, remote: RemoteDocuments) {
        this.#mirrors = mirrors;
        this.#output = output;
        this.#remote = remote;
        this.#status.command = "mpp.showOutput";
        this.#deletions.onDidDelete((uri) => {
            this.#clearMarkersUnder(uri.fsPath);
        });
    }

    idle(mirror: Mirror | undefined): void {
        if (mirror === undefined) {
            this.#status.hide();
            return;
        }
        this.#show("$(cloud)", `${mirror.state.project}@${mirror.state.connection}`, mirror.root);
    }

    busy(mirror: Mirror, activity: string): void {
        this.#show("$(sync~spin)", `${mirror.state.project}: ${activity}`, mirror.root);
    }

    async compare(mirror: Mirror, path: string): Promise<void> {
        const item = itemOf(path);
        if (item === undefined) {
            throw new Error(`${path} is not a mirrored item`);
        }
        const remote = remoteUri(mirror.state.connection, mirror.state.project, item);
        this.#remote.refresh(remote);
        const title = `${path} (server ↔ local)`;
        await vscode.commands.executeCommand("vscode.diff", remote, this.#mirrors.uriOf(mirror, path), title);
    }

    clearMarkers(mirror: Mirror, path: string): void {
        this.#diagnostics.delete(this.#mirrors.uriOf(mirror, path));
    }

    reportPush(mirror: Mirror, result: PushResult, inspectedPath?: string): void {
        if (inspectedPath === undefined) {
            this.#clearMarkersUnder(mirror.root);
        } else {
            this.clearMarkers(mirror, inspectedPath);
        }
        const pushed = result.outcomes.filter((outcome) => outcome.kind === "pushed" || outcome.kind === "deleted");
        for (const outcome of result.outcomes) {
            this.#reportOutcome(mirror, outcome);
        }
        const refused = result.outcomes.length - pushed.length;
        const summary = refused === 0 ? `pushed ${pushed.length}` : `pushed ${pushed.length}, ${refused} not pushed`;
        this.#show(refused === 0 ? "$(check)" : "$(warning)", `${mirror.state.project}: ${summary}`, mirror.root);
        this.#remote.refreshAll();
        if (pushed.length > 0) {
            this.#serverChanged.fire(mirror);
        }
    }

    reportPull(mirror: Mirror, report: PullReport): void {
        const summary = `pulled ${report.pulled.length}, removed ${report.removed.length}`;
        this.#output.info(`${mirror.state.project}@${mirror.state.connection}: ${summary}`);
        report.pulled.forEach((path) => {
            this.#diagnostics.delete(this.#mirrors.uriOf(mirror, path));
        });
        if (report.plan.collisions.length > 0) {
            void vscode.window.showWarningMessage(
                `Not pulled, because their names differ only by case on this file system: ${report.plan.collisions.join(", ")}`,
            );
        }
        report.plan.conflicts.forEach((entry) => {
            void this.resolveConflict(mirror, entry);
        });
        this.#show(
            report.plan.conflicts.length === 0 ? "$(check)" : "$(warning)",
            `${mirror.state.project}: ${summary}`,
            mirror.root,
        );
    }

    async resolveConflict(mirror: Mirror, entry: Entry): Promise<void> {
        const choice = await vscode.window.showWarningMessage(
            `${entry.path} changed both here and on the server.`,
            COMPARE,
            OVERWRITE,
            TAKE_SERVER,
        );
        try {
            if (choice === COMPARE) {
                await this.compare(mirror, entry.path);
            } else if (choice === OVERWRITE) {
                const result = await this.#mirrors.overwrite(mirror, await this.#fresh(mirror, entry));
                this.reportPush(mirror, result, entry.path);
            } else if (choice === TAKE_SERVER) {
                const pulled = await this.#mirrors.takeServerVersion(mirror, await this.#fresh(mirror, entry));
                this.#output.info(`took the server version of ${pulled.pulled.join(", ") || entry.path}`);
            }
        } catch (failure) {
            this.#output.fail(`Resolving ${entry.path}`, failure);
        }
    }

    dispose(): void {
        this.#status.dispose();
        this.#diagnostics.dispose();
        this.#serverChanged.dispose();
        this.#deletions.dispose();
    }

    async #fresh(mirror: Mirror, entry: Entry): Promise<Entry> {
        return (await this.#mirrors.entryOf(mirror, entry.path)) ?? entry;
    }

    #reportOutcome(mirror: Mirror, outcome: PushOutcome): void {
        const uri = this.#mirrors.uriOf(mirror, outcome.path);
        switch (outcome.kind) {
            case "pushed":
                this.#output.info(`pushed ${outcome.path} (version ${String(outcome.version)})`);
                return;
            case "deleted":
                this.#output.info(`deleted ${outcome.path} on the server`);
                return;
            case "conflict":
                this.#output.info(`conflict on ${outcome.path}: ${outcome.message}`);
                void this.#mirrors.entryOf(mirror, outcome.path).then(
                    (entry) => (entry === undefined ? undefined : this.resolveConflict(mirror, entry)),
                    (failure: unknown) => {
                        this.#output.fail(`Checking ${outcome.path}`, failure);
                    },
                );
                return;
            case "refused":
                this.#refused(uri, outcome);
        }
    }

    #refused(uri: vscode.Uri, outcome: Extract<PushOutcome, { kind: "refused" }>): void {
        const code =
            outcome.code === undefined || outcome.message.includes(`(${outcome.code})`) ? "" : ` (${outcome.code})`;
        this.#output.channel.error(`refused ${outcome.path}${code}: ${outcome.message}`);
        const line = Math.max((outcome.line ?? 1) - 1, 0);
        const column = Math.max((outcome.column ?? 1) - 1, 0);
        const diagnostic = new vscode.Diagnostic(
            new vscode.Range(line, column, line, column + 1),
            `${outcome.message}${code}`,
            vscode.DiagnosticSeverity.Error,
        );
        diagnostic.source = "MPP";
        this.#diagnostics.set(uri, [diagnostic]);
        void vscode.window.showErrorMessage(`MPP refused ${outcome.path}${code}: ${outcome.message}`);
    }

    #clearMarkersUnder(folder: string): void {
        const marked: vscode.Uri[] = [];
        this.#diagnostics.forEach((uri) => {
            if (uri.fsPath === folder || uri.fsPath.startsWith(folder + sep)) {
                marked.push(uri);
            }
        });
        marked.forEach((uri) => {
            this.#diagnostics.delete(uri);
        });
    }

    #show(icon: string, text: string, tooltip: string): void {
        this.#status.text = `${icon} ${text}`;
        this.#status.tooltip = tooltip;
        this.#status.show();
    }
}
