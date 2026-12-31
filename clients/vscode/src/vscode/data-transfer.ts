import { open, readFile } from "node:fs/promises";
import { basename } from "node:path";
import type { Collection, Document, Stored } from "mpp-client";
import * as vscode from "vscode";
import type { BrowseForm } from "../core/browser-messages.js";
import {
    batchesOf,
    documentsIn,
    EXPORT_PAGE,
    exportEnd,
    exportLines,
    exportStart,
    formatOf,
    IMPORT_BATCH,
} from "../core/data-transfer.js";
import { pageOf, queryOf } from "../core/document-query.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Output } from "./output.js";

const IMPORT = "Import";
const FILE_FILTERS = { "JSON Lines or JSON": ["jsonl", "ndjson", "json"] };

export interface DocumentsTarget {
    readonly connection: string;
    readonly project: string;
    readonly collection: string;
}

type DocumentCollection = Collection<Document, Stored<Document>>;

function plural(count: number, noun: string): string {
    return `${count.toLocaleString("en-US")} ${noun}${count === 1 ? "" : "s"}`;
}

function exportForm(form: BrowseForm | undefined): BrowseForm {
    const sorted = form?.sort !== undefined && form.sort.field.trim() !== "";
    return {
        conditions: form?.conditions ?? [],
        match: form?.match ?? "all",
        sort: sorted ? form.sort : { field: "_id", order: "ASC" },
        pageSize: EXPORT_PAGE,
    };
}

export class DataTransfer {
    readonly #connections: ConnectionStore;
    readonly #output: Output;

    constructor(connections: ConnectionStore, output: Output) {
        this.#connections = connections;
        this.#output = output;
    }

    async importDocuments(target: DocumentsTarget): Promise<boolean> {
        const [file] =
            (await vscode.window.showOpenDialog({
                canSelectMany: false,
                filters: FILE_FILTERS,
                openLabel: `Import into ${target.collection}`,
            })) ?? [];
        if (file === undefined) {
            return false;
        }
        const documents = documentsIn(await readFile(file.fsPath, "utf8"), basename(file.fsPath));
        const confirmed = await vscode.window.showWarningMessage(
            `Import ${plural(documents.length, "document")} into ${target.collection}?`,
            { modal: true, detail: "Documents whose _id exists are replaced." },
            IMPORT,
        );
        if (confirmed !== IMPORT) {
            return false;
        }
        const totals = { inserted: 0, updated: 0, batches: 0 };
        const batches = batchesOf(documents, IMPORT_BATCH);
        for (const batch of batches) {
            try {
                const saved = await this.#use(target, (collection) => collection.bulkSave(batch));
                totals.inserted += saved.insertedIds.length;
                totals.updated += saved.updatedIds.length;
                totals.batches += 1;
            } catch (failure) {
                throw new Error(
                    `the import stopped after ${totals.batches} of ${batches.length} batches of ${IMPORT_BATCH}: ${(failure as Error).message}`,
                    { cause: failure },
                );
            }
        }
        this.#output.channel.info(
            `${target.project}: imported ${basename(file.fsPath)} into ${target.collection}: ${totals.inserted} inserted, ${totals.updated} updated`,
        );
        return true;
    }

    async exportDocuments(target: DocumentsTarget, form?: BrowseForm): Promise<void> {
        const file = await vscode.window.showSaveDialog({
            filters: FILE_FILTERS,
            defaultUri: vscode.Uri.file(`${target.collection}.jsonl`),
            saveLabel: "Export",
        });
        if (file === undefined) {
            return;
        }
        const format = formatOf(file.fsPath);
        const query = exportForm(form);
        const handle = await open(file.fsPath, "w");
        let written = 0;
        try {
            await handle.write(exportStart(format));
            for (let more = true; more;) {
                const rows = await this.#use(target, (collection) =>
                    queryOf(collection.query(), query, written).toDocuments(),
                );
                const page = pageOf(rows, EXPORT_PAGE);
                await handle.write(exportLines(page.rows, format, written === 0));
                written += page.rows.length;
                more = page.hasMore;
            }
            await handle.write(exportEnd(format, written === 0));
        } finally {
            await handle.close();
        }
        this.#output.channel.info(
            `${target.project}: exported ${plural(written, "document")} of ${target.collection} to ${file.fsPath}`,
        );
    }

    #use<V>(target: DocumentsTarget, action: (collection: DocumentCollection) => Promise<V>): Promise<V> {
        return this.#connections.use(target.connection, (client) =>
            action(client.project(target.project).collection(target.collection)),
        );
    }
}
