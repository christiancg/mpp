import * as vscode from "vscode";
import { ClientGateway } from "../core/catalogue.js";
import { itemOf, pathOf, type MirrorItem } from "../core/layout.js";
import type { ConnectionStore } from "./connection-store.js";

export const REMOTE_SCHEME = "mpp-remote";

export interface RemoteTarget {
    readonly connection: string;
    readonly project: string;
    readonly path: string;
    readonly item: MirrorItem;
}

export function remoteUri(connection: string, project: string, item: MirrorItem): vscode.Uri {
    const path = `/${encodeURIComponent(connection)}/${encodeURIComponent(project)}/${pathOf(item)}`;
    return vscode.Uri.from({ scheme: REMOTE_SCHEME, path });
}

export function remoteTargetOf(uri: vscode.Uri): RemoteTarget | undefined {
    const [, connection, project, ...rest] = uri.path.split("/");
    const path = rest.join("/");
    const item = itemOf(path);
    if (connection === undefined || project === undefined || item === undefined) {
        return undefined;
    }
    return { connection: decodeURIComponent(connection), project: decodeURIComponent(project), path, item };
}

export class RemoteDocuments implements vscode.TextDocumentContentProvider, vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #changed = new vscode.EventEmitter<vscode.Uri>();
    readonly onDidChange = this.#changed.event;
    readonly #registration: vscode.Disposable;

    constructor(connections: ConnectionStore) {
        this.#connections = connections;
        this.#registration = vscode.workspace.registerTextDocumentContentProvider(REMOTE_SCHEME, this);
    }

    async provideTextDocumentContent(uri: vscode.Uri): Promise<string> {
        const target = remoteTargetOf(uri);
        if (target === undefined) {
            return "";
        }
        const content = await this.#connections.use(target.connection, (client) =>
            new ClientGateway(client.project(target.project)).read(target.item),
        );
        return content === undefined ? "" : Buffer.from(content).toString("utf8");
    }

    refresh(uri: vscode.Uri): void {
        this.#changed.fire(uri);
    }

    refreshAll(): void {
        for (const document of vscode.workspace.textDocuments) {
            if (document.uri.scheme === REMOTE_SCHEME) {
                this.#changed.fire(document.uri);
            }
        }
    }

    dispose(): void {
        this.#registration.dispose();
        this.#changed.dispose();
    }
}
