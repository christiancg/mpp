import type { Indexes } from "mpp-client";
import * as vscode from "vscode";
import { indexFieldsOf, indexFieldsProblem, indexKindOf, type NewIndexKind } from "../core/creation.js";
import { INDEXES_NAME, ItemKind, pathOf } from "../core/layout.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirrors } from "./mirrors.js";
import type { Output } from "./output.js";
import type { TreeNode } from "./server-tree.js";

const DROP = "Drop";

const KINDS: readonly (vscode.QuickPickItem & { readonly indexKind: NewIndexKind })[] = [
    { label: "Index", description: "one field", indexKind: "index" },
    {
        label: "Compound index",
        description: "2 to 4 fields, used by an AND of EQUALS on all of them",
        indexKind: "compound",
    },
    { label: "Unique index", description: "refuses a second document with the same value", indexKind: "unique" },
    { label: "Text index", description: "word search on one text field", indexKind: "text" },
];

export interface IndexTarget {
    readonly connection: string;
    readonly project: string;
    readonly collection: string;
}

function create(indexes: Indexes, kind: NewIndexKind, fields: readonly string[]): Promise<void> {
    const [first = "", ...rest] = fields;
    switch (kind) {
        case "index":
            return indexes.create(first);
        case "compound":
            return indexes.createCompound(first, ...rest);
        case "unique":
            return indexes.createUnique(first, ...rest);
        case "text":
            return indexes.createText(first);
    }
}

export class IndexCommands {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #output: Output;

    constructor(connections: ConnectionStore, mirrors: Mirrors, output: Output) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#output = output;
    }

    async newIndex(target: IndexTarget): Promise<boolean> {
        const picked = await vscode.window.showQuickPick(KINDS, {
            placeHolder: `Which kind of index on ${target.collection}?`,
        });
        const text =
            picked === undefined
                ? undefined
                : await vscode.window.showInputBox({
                      prompt:
                          picked.indexKind === "compound" || picked.indexKind === "unique"
                              ? "Fields, separated by commas"
                              : "Field",
                      validateInput: (value) => indexFieldsProblem(value, picked.indexKind),
                  });
        if (picked === undefined || text === undefined) {
            return false;
        }
        const fields = indexFieldsOf(text);
        await this.#indexes(target, (indexes) => create(indexes, picked.indexKind, fields));
        this.#output.channel.info(
            `${target.project}: created the ${picked.label.toLowerCase()} ${fields.join(",")} on ${target.collection}`,
        );
        await this.#pullIndexes(target);
        return true;
    }

    async dropIndex(node: Extract<TreeNode, { type: "index" }>): Promise<boolean> {
        const { fieldName, text } = node.index;
        const confirmed = await vscode.window.showWarningMessage(
            `Drop the ${indexKindOf(node.index)} ${fieldName} on ${node.collection}?`,
            { modal: true, detail: "Queries that used it scan the collection until it is created again." },
            DROP,
        );
        if (confirmed !== DROP) {
            return false;
        }
        await this.#indexes(node, (indexes) => (text ? indexes.dropText(fieldName) : indexes.drop(fieldName)));
        this.#output.channel.info(`${node.project}: dropped the index ${fieldName} on ${node.collection}`);
        await this.#pullIndexes(node);
        return true;
    }

    #indexes(target: IndexTarget, action: (indexes: Indexes) => Promise<void>): Promise<void> {
        return this.#connections.use(target.connection, (client) =>
            action(client.project(target.project).collection(target.collection).indexes()),
        );
    }

    async #pullIndexes(target: IndexTarget): Promise<void> {
        const mirror = this.#mirrors.of(target.connection, target.project);
        if (mirror !== undefined) {
            const path = pathOf({ kind: ItemKind.INDEXES, name: INDEXES_NAME, collection: target.collection });
            await this.#mirrors.pull(mirror, new Set([path]));
        }
    }
}
