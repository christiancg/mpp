import * as vscode from "vscode";
import { ItemStatus } from "../core/classify.js";
import { itemOf } from "../core/layout.js";
import type { Entry } from "../core/plans.js";
import { sha256 } from "../core/state.js";
import { ConnectionStore } from "./connection-store.js";
import type { Mirror, Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";
import { remoteUri } from "./remote-documents.js";

interface Control {
    readonly sourceControl: vscode.SourceControl;
    readonly conflicts: vscode.SourceControlResourceGroup;
    readonly changes: vscode.SourceControlResourceGroup;
    readonly incoming: vscode.SourceControlResourceGroup;
}

const GROUP_OF: Readonly<Partial<Record<ItemStatus, "conflicts" | "changes" | "incoming">>> = {
    conflict: "conflicts",
    localModified: "changes",
    localOnly: "changes",
    localDeleted: "changes",
    remoteModified: "incoming",
    remoteOnly: "incoming",
    remoteDeleted: "incoming",
};

const BADGES: Readonly<Partial<Record<ItemStatus, { badge: string; tooltip: string; color: string }>>> = {
    conflict: {
        badge: "!",
        tooltip: "Changed here and on the server",
        color: "gitDecoration.conflictingResourceForeground",
    },
    localModified: {
        badge: "M",
        tooltip: "Changed here, not pushed",
        color: "gitDecoration.modifiedResourceForeground",
    },
    localOnly: { badge: "A", tooltip: "New here, not pushed", color: "gitDecoration.addedResourceForeground" },
    remoteModified: {
        badge: "↓",
        tooltip: "Changed on the server",
        color: "gitDecoration.stageModifiedResourceForeground",
    },
    remoteDeleted: { badge: "D", tooltip: "Deleted on the server", color: "gitDecoration.deletedResourceForeground" },
};

const UNBADGED_TOOLTIPS: Readonly<Partial<Record<ItemStatus, string>>> = {
    remoteOnly: "New on the server",
    localDeleted: "Deleted here, not pushed",
};

export class MirrorScm implements vscode.Disposable, vscode.FileDecorationProvider, vscode.QuickDiffProvider {
    readonly #mirrors: Mirrors;
    readonly #output: Output;
    readonly #controls = new Map<string, Control>();
    readonly #statuses = new Map<string, ItemStatus>();
    readonly #decorationsChanged = new vscode.EventEmitter<vscode.Uri[]>();
    readonly onDidChangeFileDecorations = this.#decorationsChanged.event;
    readonly #disposables: vscode.Disposable[] = [];
    readonly #refreshing = new Set<string>();
    #timer: NodeJS.Timeout | undefined;

    constructor(mirrors: Mirrors, output: Output) {
        this.#mirrors = mirrors;
        this.#output = output;
        this.#disposables.push(
            vscode.window.registerFileDecorationProvider(this),
            mirrors.onDidChange((mirror) => void this.refresh(mirror)),
            vscode.workspace.onDidChangeConfiguration((change) => {
                if (change.affectsConfiguration("mpp.remotePollIntervalMs")) {
                    this.#schedule();
                }
            }),
        );
        this.#schedule();
    }

    async refresh(only?: Mirror): Promise<void> {
        for (const mirror of only === undefined ? this.#mirrors.all() : [only]) {
            if (this.#refreshing.has(mirror.root)) {
                continue;
            }
            this.#refreshing.add(mirror.root);
            try {
                this.#apply(mirror, await this.#mirrors.inspect(mirror));
            } catch (failure) {
                this.#output.info(
                    `could not check ${mirror.state.project}@${mirror.state.connection}: ${(failure as Error).message}`,
                );
            } finally {
                this.#refreshing.delete(mirror.root);
            }
        }
    }

    provideFileDecoration(uri: vscode.Uri): vscode.FileDecoration | undefined {
        const status = this.#statuses.get(uri.toString());
        const badge = status === undefined ? undefined : BADGES[status];
        return badge === undefined
            ? undefined
            : new vscode.FileDecoration(badge.badge, badge.tooltip, new vscode.ThemeColor(badge.color));
    }

    provideOriginalResource(uri: vscode.Uri): vscode.Uri | undefined {
        const mirror = this.#mirrors.mirrorOf(uri);
        const path = mirror === undefined ? undefined : this.#mirrors.relativePath(mirror, uri);
        const status = this.#statuses.get(uri.toString());
        if (mirror === undefined || path === undefined || status === undefined || status === ItemStatus.LOCAL_ONLY) {
            return undefined;
        }
        const item = itemOf(path);
        return item === undefined ? undefined : remoteUri(mirror.state.connection, mirror.state.project, item);
    }

    dispose(): void {
        clearInterval(this.#timer);
        this.#disposables.forEach((disposable) => {
            disposable.dispose();
        });
        this.#controls.forEach((control) => {
            control.sourceControl.dispose();
        });
        this.#decorationsChanged.dispose();
    }

    #apply(mirror: Mirror, entries: readonly Entry[]): void {
        const control = this.#controlOf(mirror);
        const previous = [...this.#statuses.keys()].filter((key) =>
            key.startsWith(vscode.Uri.file(mirror.root).toString()),
        );
        previous.forEach((key) => this.#statuses.delete(key));
        const groups: Record<"conflicts" | "changes" | "incoming", vscode.SourceControlResourceState[]> = {
            conflicts: [],
            changes: [],
            incoming: [],
        };
        for (const entry of entries) {
            const uri = this.#mirrors.uriOf(mirror, entry.path);
            if (entry.status !== ItemStatus.UNCHANGED && entry.status !== ItemStatus.BOTH_DELETED) {
                this.#statuses.set(uri.toString(), entry.status);
            }
            const group = GROUP_OF[entry.status];
            if (group !== undefined) {
                groups[group].push(MirrorScm.#resource(uri, entry));
            }
        }
        control.conflicts.resourceStates = groups.conflicts;
        control.changes.resourceStates = groups.changes;
        control.incoming.resourceStates = groups.incoming;
        control.sourceControl.count = groups.conflicts.length + groups.changes.length + groups.incoming.length;
        this.#decorationsChanged.fire([
            ...previous.map((key) => vscode.Uri.parse(key)),
            ...entries.map((entry) => this.#mirrors.uriOf(mirror, entry.path)),
        ]);
    }

    #controlOf(mirror: Mirror): Control {
        const existing = this.#controls.get(mirror.root);
        if (existing !== undefined) {
            return existing;
        }
        const sourceControl = vscode.scm.createSourceControl(
            `mpp-${sha256(new TextEncoder().encode(mirror.root)).slice(0, 16)}`,
            `MPP ${mirror.state.project}@${mirror.state.connection}`,
            vscode.Uri.file(mirror.root),
        );
        sourceControl.inputBox.visible = false;
        sourceControl.quickDiffProvider = this;
        const control = {
            sourceControl,
            conflicts: sourceControl.createResourceGroup("conflicts", "Conflicts"),
            changes: sourceControl.createResourceGroup("changes", "Changes"),
            incoming: sourceControl.createResourceGroup("incoming", "Incoming"),
        };
        control.conflicts.hideWhenEmpty = true;
        control.incoming.hideWhenEmpty = true;
        this.#controls.set(mirror.root, control);
        return control;
    }

    #schedule(): void {
        clearInterval(this.#timer);
        const intervalMs = ConnectionStore.number("remotePollIntervalMs", 30_000);
        this.#timer = intervalMs > 0 ? setInterval(() => void this.refresh(), intervalMs) : undefined;
    }

    static #resource(uri: vscode.Uri, entry: Entry): vscode.SourceControlResourceState {
        const deleted = entry.status === ItemStatus.LOCAL_DELETED || entry.status === ItemStatus.REMOTE_DELETED;
        const tooltip = BADGES[entry.status]?.tooltip ?? UNBADGED_TOOLTIPS[entry.status] ?? "";
        return {
            resourceUri: uri,
            decorations: { strikeThrough: deleted, tooltip },
            command: { command: "mpp.compareWithServer", title: "Compare with Server", arguments: [uri] },
        };
    }
}
