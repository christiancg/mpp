import { access } from "node:fs/promises";
import { join } from "node:path";
import * as vscode from "vscode";
import { ItemKind, itemOf, kindLabel, pathOf } from "../core/layout.js";
import {
    procedureNameOf,
    procedureReferences,
    referenceAt,
    REFERENCES_A_PROCEDURE,
    type ProcedureReference,
} from "../core/procedure-references.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirrors } from "./mirrors.js";
import { REMOTE_SCHEME, remoteTargetOf, remoteUri } from "./remote-documents.js";
import type { TreeNode } from "./server-tree.js";

interface ProjectPlace {
    readonly connection: string;
    readonly project: string;
}

export const PROCEDURE_LINK_SELECTOR: vscode.DocumentSelector = [
    ...[
        "**/collections/*/triggers/*.json",
        "**/schedules/*.json",
        "**/entrypoints/*.json",
        "**/middlewares/*.json",
    ].map((pattern) => ({ scheme: "file", pattern })),
    { scheme: REMOTE_SCHEME },
];

async function exists(path: string): Promise<boolean> {
    return access(path).then(
        () => true,
        () => false,
    );
}

function rangeOf(document: vscode.TextDocument, reference: ProcedureReference): vscode.Range {
    return new vscode.Range(document.positionAt(reference.start), document.positionAt(reference.end));
}

export class ProcedureLinks implements vscode.DocumentLinkProvider, vscode.DefinitionProvider {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;

    constructor(connections: ConnectionStore, mirrors: Mirrors) {
        this.#connections = connections;
        this.#mirrors = mirrors;
    }

    async provideDocumentLinks(document: vscode.TextDocument): Promise<vscode.DocumentLink[]> {
        const place = this.#placeOf(document.uri);
        if (place === undefined) {
            return [];
        }
        const links: vscode.DocumentLink[] = [];
        for (const reference of procedureReferences(document.getText())) {
            const target = await this.target(place, reference.name);
            if (target !== undefined) {
                const link = new vscode.DocumentLink(rangeOf(document, reference), target);
                link.tooltip = `Open procedure ${reference.name}`;
                links.push(link);
            }
        }
        return links;
    }

    async provideDefinition(
        document: vscode.TextDocument,
        position: vscode.Position,
    ): Promise<vscode.LocationLink[] | undefined> {
        const place = this.#placeOf(document.uri);
        const reference =
            place === undefined ? undefined : referenceAt(document.getText(), document.offsetAt(position));
        const target =
            place === undefined || reference === undefined ? undefined : await this.target(place, reference.name);
        if (reference === undefined || target === undefined) {
            return undefined;
        }
        return [
            {
                originSelectionRange: rangeOf(document, reference),
                targetUri: target,
                targetRange: new vscode.Range(0, 0, 0, 0),
            },
        ];
    }

    async target(place: ProjectPlace, name: string): Promise<vscode.Uri | undefined> {
        const item = { kind: ItemKind.PROCEDURE, name };
        const mirror = this.#mirrors
            .all()
            .find(
                (candidate) =>
                    candidate.state.connection === place.connection && candidate.state.project === place.project,
            );
        const local = mirror === undefined ? undefined : join(mirror.root, pathOf(item));
        if (local !== undefined && (await exists(local))) {
            return vscode.Uri.file(local);
        }
        return (await this.#missingOnServer(place, name))
            ? undefined
            : remoteUri(place.connection, place.project, item);
    }

    async openFrom(node: Extract<TreeNode, { type: "item" }>): Promise<void> {
        const name = procedureNameOf(node.info);
        if (name === undefined) {
            await vscode.window.showErrorMessage(`${kindLabel(node.item.kind)} ${node.item.name} names no procedure.`);
            return;
        }
        const target = await this.target(node, name);
        if (target === undefined) {
            await vscode.window.showErrorMessage(`Procedure ${name} does not exist in ${node.project}.`);
            return;
        }
        await vscode.commands.executeCommand("vscode.open", target);
    }

    async #missingOnServer(place: ProjectPlace, name: string): Promise<boolean> {
        try {
            const listed = await this.#connections.use(place.connection, (client) =>
                client.project(place.project).procedures().list(false),
            );
            return !listed.some((procedure) => procedure.name === name);
        } catch {
            return false;
        }
    }

    #placeOf(uri: vscode.Uri): ProjectPlace | undefined {
        if (uri.scheme === REMOTE_SCHEME) {
            const remote = remoteTargetOf(uri);
            return remote !== undefined && REFERENCES_A_PROCEDURE.has(remote.item.kind) ? remote : undefined;
        }
        const mirror = this.#mirrors.mirrorOf(uri);
        const item = mirror === undefined ? undefined : itemOf(this.#mirrors.relativePath(mirror, uri));
        return mirror !== undefined && item !== undefined && REFERENCES_A_PROCEDURE.has(item.kind)
            ? mirror.state
            : undefined;
    }
}
