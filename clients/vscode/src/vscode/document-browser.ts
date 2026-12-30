import { ForbiddenError, type Collection, type Document, type Filter, type Stored } from "mpp-client";
import * as vscode from "vscode";
import {
    LIVE_UPDATE_ID,
    type BrowseForm,
    type BrowseRequest,
    type BrowserReply,
    type BrowserRequest,
    type BulkRequest,
    type ExplainRequest,
    type LiveRequest,
    type RequestEnvelope,
} from "../core/browser-messages.js";
import {
    browserRequestOf,
    fieldsOf,
    filtered,
    pageReplyOf,
    pipelineReplyOf,
    queryOf,
    requiredFilterOf,
} from "../core/document-query.js";
import { ItemKind, type MirrorItem } from "../core/layout.js";
import { explainText } from "../core/explain.js";
import { pipelineSteps } from "../core/query.js";
import { BrowserLive } from "./browser-live.js";
import { ConnectionStore } from "./connection-store.js";
import { browserHtml } from "./document-browser-html.js";
import { remoteUri } from "./remote-documents.js";
import type { TreeNode } from "./server-tree.js";

export interface BrowserTarget {
    readonly connection: string;
    readonly project: string;
    readonly collection: string;
}

const FORM_KEY = "mpp.browse/";

type DocumentCollection = Collection<Document, Stored<Document>>;

function keyOf(target: BrowserTarget): string {
    return JSON.stringify([target.connection, target.project, target.collection]);
}

function documentItem(target: BrowserTarget, id: string): MirrorItem {
    return { kind: ItemKind.DOCUMENT, name: id, collection: target.collection };
}

function plural(count: number, noun: string): string {
    return `${count.toLocaleString("en-US")} ${noun}${count === 1 ? "" : "s"}`;
}

export class DocumentBrowser implements vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #memory: vscode.Memento;
    readonly #scripts: vscode.Uri;
    readonly #panels = new Map<string, vscode.WebviewPanel>();
    readonly #subscription: vscode.Disposable;
    readonly #live: BrowserLive;
    readonly #lastRequests = new Map<string, BrowseRequest>();

    constructor(connections: ConnectionStore, memory: vscode.Memento, extensionUri: vscode.Uri) {
        this.#connections = connections;
        this.#memory = memory;
        this.#scripts = vscode.Uri.joinPath(extensionUri, "dist");
        this.#live = new BrowserLive(connections);
        this.#subscription = connections.onDidChange(() => {
            this.#closeRemoved();
        });
    }

    openKeys(): string[] {
        return [...this.#panels.keys()];
    }

    liveKeys(): string[] {
        return this.#live.keys();
    }

    formOf(target: BrowserTarget): BrowseForm {
        return (
            this.#memory.get<BrowseForm>(FORM_KEY + keyOf(target)) ?? {
                conditions: [],
                match: "all",
                sort: { field: "_id", order: "ASC" },
                pageSize: ConnectionStore.number("documentPageSize", 50),
            }
        );
    }

    open(target: BrowserTarget): void {
        const key = keyOf(target);
        const existing = this.#panels.get(key);
        if (existing !== undefined) {
            existing.reveal();
            return;
        }
        const title = `${target.collection} (${target.project}@${target.connection})`;
        const panel = vscode.window.createWebviewPanel("mppDocuments", title, vscode.ViewColumn.Active, {
            enableScripts: true,
            retainContextWhenHidden: true,
            localResourceRoots: [this.#scripts],
        });
        const scriptUri = panel.webview.asWebviewUri(vscode.Uri.joinPath(this.#scripts, "document-browser.js"));
        panel.webview.html = browserHtml(
            { cspSource: panel.webview.cspSource, scriptUri: scriptUri.toString() },
            { title, form: this.formOf(target) },
        );
        panel.webview.onDidReceiveMessage(async (message: Partial<RequestEnvelope>) => {
            const reply = await this.handle(target, message.request);
            await panel.webview.postMessage({ id: message.id, reply });
        });
        panel.onDidDispose(() => {
            this.#panels.delete(key);
            this.#lastRequests.delete(key);
            void this.#live.stop(key);
        });
        this.#panels.set(key, panel);
    }

    async handle(target: BrowserTarget, message: unknown): Promise<BrowserReply> {
        try {
            return await this.#answer(target, browserRequestOf(message));
        } catch (failure) {
            return { kind: "failure", message: (failure as Error).message };
        }
    }

    dispose(): void {
        this.#subscription.dispose();
        this.#live.dispose();
        [...this.#panels.values()].forEach((panel) => {
            panel.dispose();
        });
    }

    async #answer(target: BrowserTarget, request: BrowserRequest): Promise<BrowserReply> {
        switch (request.kind) {
            case "browse":
                return this.#browseFollowing(target, request);
            case "pipeline":
                return this.#pipeline(target, request.text);
            case "open":
                await vscode.commands.executeCommand(
                    "vscode.open",
                    remoteUri(target.connection, target.project, documentItem(target, request.id)),
                );
                return { kind: "done" };
            case "edit":
                await vscode.commands.executeCommand("mpp.editDocument", this.#itemNode(target, request.id));
                return { kind: "done" };
            case "delete":
                return this.#delete(target, request.id);
            case "deleteMatching":
            case "updateMatching":
                return this.#bulk(target, request);
            case "newDocument":
                await vscode.commands.executeCommand("mpp.newDocument", this.#documentsNode(target));
                return { kind: "done" };
            case "export":
                await vscode.commands.executeCommand("mpp.exportDocuments", this.#documentsNode(target), request);
                return { kind: "done" };
            case "explain":
                return this.#explain(target, request);
            case "live":
                return this.#toggleLive(target, request);
        }
    }

    async #browseFollowing(target: BrowserTarget, request: BrowseRequest): Promise<BrowserReply> {
        const reply = await this.#browse(target, request);
        if (this.#live.isFollowing(keyOf(target))) {
            await this.#follow(target, request);
        }
        return reply;
    }

    async #explain(target: BrowserTarget, request: ExplainRequest): Promise<BrowserReply> {
        const started = Date.now();
        const pipeline = request.pipeline;
        const result = await this.#use(target, (collection) =>
            pipeline === undefined
                ? queryOf(collection.query(), request, 0).analyze()
                : collection
                      .query()
                      .raw(...pipelineSteps(pipeline))
                      .analyze(),
        );
        return { kind: "explain", analysis: explainText(result), durationMs: Date.now() - started };
    }

    async #toggleLive(target: BrowserTarget, request: LiveRequest): Promise<BrowserReply> {
        if (!request.on) {
            await this.#live.stop(keyOf(target));
            return { kind: "live", on: false, notice: undefined };
        }
        const { conditions, match, sort, pageSize } = request;
        this.#lastRequests.set(keyOf(target), { kind: "browse", conditions, match, sort, pageSize, skip: 0 });
        await this.#follow(target, request);
        return { kind: "live", on: true, notice: undefined };
    }

    async #follow(target: BrowserTarget, form: BrowseForm): Promise<void> {
        const key = keyOf(target);
        await this.#live.follow(key, target, form, {
            onChange: async () => {
                const request = this.#lastRequests.get(key) ?? this.#lastBrowse(target);
                await this.#post(key, await this.handle(target, request), "updated live");
            },
            onStopped: async (reason) => {
                await this.#post(key, { kind: "live", on: false, notice: `live stopped: ${reason}` });
            },
        });
    }

    async #post(key: string, reply: BrowserReply, notice?: string): Promise<void> {
        const shown = notice !== undefined && reply.kind === "page" ? { ...reply, notice } : reply;
        await this.#panels.get(key)?.webview.postMessage({ id: LIVE_UPDATE_ID, reply: shown });
    }

    async #browse(target: BrowserTarget, request: BrowseRequest, notice?: string): Promise<BrowserReply> {
        this.#lastRequests.set(keyOf(target), { ...request, kind: "browse" });
        const started = Date.now();
        const { rows, matching } = await this.#use(target, async (collection) => {
            const [rows, matching] = await Promise.all([
                queryOf(collection.query(), request, request.skip).toDocuments(),
                filtered(collection.query(), request).count(),
            ]);
            return { rows, matching };
        });
        const form: BrowseForm = {
            conditions: request.conditions,
            match: request.match,
            sort: request.sort,
            pageSize: request.pageSize,
        };
        await this.#memory.update(FORM_KEY + keyOf(target), form);
        return pageReplyOf(rows, {
            skip: request.skip,
            pageSize: request.pageSize,
            matching,
            durationMs: Date.now() - started,
            ...(notice === undefined ? {} : { notice }),
        });
    }

    async #pipeline(target: BrowserTarget, text: string): Promise<BrowserReply> {
        const steps = pipelineSteps(text);
        const started = Date.now();
        try {
            const rows = await this.#use(target, (collection) =>
                collection
                    .query()
                    .raw(...steps)
                    .toDocuments(),
            );
            return pipelineReplyOf(rows, Date.now() - started);
        } catch (failure) {
            if (failure instanceof ForbiddenError) {
                return {
                    kind: "failure",
                    message: `pipeline mode needs READ on ${target.collection} (${failure.message})`,
                };
            }
            throw failure;
        }
    }

    async #delete(target: BrowserTarget, id: string): Promise<BrowserReply> {
        const confirmed = await vscode.window.showWarningMessage(
            `Delete ${id} from ${target.collection}?`,
            { modal: true, detail: "The document can't be restored." },
            "Delete",
        );
        if (confirmed !== "Delete") {
            return { kind: "done" };
        }
        await this.#use(target, (collection) => collection.delete(id));
        return this.#browse(target, this.#lastBrowse(target), `deleted ${id}`);
    }

    async #bulk(target: BrowserTarget, request: BulkRequest): Promise<BrowserReply> {
        const updating = request.kind === "updateMatching";
        const fields = updating ? fieldsOf(request.fields) : undefined;
        const filter = requiredFilterOf(request, updating ? "Update Matching" : "Delete Matching");
        const count = await this.#use(target, (collection) => collection.query().filter(filter).count());
        if (count === 0) {
            return { kind: "failure", message: "no document matches the conditions" };
        }
        const verb = updating ? "Update" : "Delete";
        const question = updating
            ? `Update ${plural(count, "document")} of ${target.collection} with ${JSON.stringify(request.fields.trim())}?`
            : `Delete ${plural(count, "document")} from ${target.collection}?`;
        const confirmed = await vscode.window.showWarningMessage(
            question,
            { modal: true, detail: "Every document matching the conditions is changed, not only this page." },
            verb,
        );
        if (confirmed !== verb) {
            return { kind: "done" };
        }
        const changed = await this.#use(target, (collection) => DocumentBrowser.#apply(collection, filter, fields));
        const notice = `${updating ? "updated" : "deleted"} ${plural(changed, "document")}`;
        return this.#browse(target, { ...request, kind: "browse", skip: 0 }, notice);
    }

    static #apply(collection: DocumentCollection, filter: Filter, fields: Document | undefined): Promise<number> {
        return fields === undefined ? collection.deleteWhere(filter) : collection.updateWhere(filter, fields);
    }

    #lastBrowse(target: BrowserTarget): BrowseRequest {
        return { kind: "browse", ...this.formOf(target), skip: 0 };
    }

    #itemNode(target: BrowserTarget, id: string): Extract<TreeNode, { type: "item" }> {
        return {
            type: "item",
            connection: target.connection,
            project: target.project,
            item: documentItem(target, id),
            info: undefined,
        };
    }

    #documentsNode(target: BrowserTarget): Extract<TreeNode, { type: "documents" }> {
        return { type: "documents", ...target };
    }

    #use<V>(target: BrowserTarget, action: (collection: DocumentCollection) => Promise<V>): Promise<V> {
        return this.#connections.use(target.connection, (client) =>
            action(client.project(target.project).collection(target.collection)),
        );
    }

    #closeRemoved(): void {
        const names = new Set(this.#connections.profiles().map((profile) => profile.name));
        for (const [key, panel] of this.#panels) {
            const [connection] = JSON.parse(key) as [string];
            if (!names.has(connection)) {
                panel.dispose();
            }
        }
    }
}
