import * as vscode from "vscode";
import { bytesOf, textOf } from "../core/codecs.js";
import { permissionsOf, permissionsText } from "../core/permissions.js";
import type { ConnectionStore } from "./connection-store.js";

export const USER_SCHEME = "mpp-user";

export function permissionUri(connection: string, username: string): vscode.Uri {
    return vscode.Uri.from({
        scheme: USER_SCHEME,
        path: `/${encodeURIComponent(connection)}/${encodeURIComponent(username)}.json`,
    });
}

export function permissionTargetOf(uri: vscode.Uri): { connection: string; username: string } {
    const [, connection, file, extra] = uri.path.split("/");
    if (connection === undefined || file?.endsWith(".json") !== true || extra !== undefined) {
        throw vscode.FileSystemError.FileNotFound(uri);
    }
    return { connection: decodeURIComponent(connection), username: decodeURIComponent(file.slice(0, -5)) };
}

export class PermissionDocuments implements vscode.FileSystemProvider, vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #changed = new vscode.EventEmitter<vscode.FileChangeEvent[]>();
    readonly onDidChangeFile = this.#changed.event;
    readonly #registration: vscode.Disposable;
    readonly #saved = new Map<string, number>();

    constructor(connections: ConnectionStore) {
        this.#connections = connections;
        this.#registration = vscode.workspace.registerFileSystemProvider(USER_SCHEME, this);
    }

    async readFile(uri: vscode.Uri): Promise<Uint8Array> {
        const { connection, username } = permissionTargetOf(uri);
        const users = await this.#connections.use(connection, (client) => client.admin().users().list());
        const user = users.find((candidate) => candidate.username === username);
        if (user === undefined) {
            throw vscode.FileSystemError.FileNotFound(uri);
        }
        return bytesOf(permissionsText(user));
    }

    async writeFile(uri: vscode.Uri, content: Uint8Array): Promise<void> {
        const { connection, username } = permissionTargetOf(uri);
        const permissions = permissionsOf(textOf(uri.path, content));
        await this.#connections.use(connection, (client) =>
            client.admin().users().changePermissions(username, permissions),
        );
        this.#saved.set(uri.toString(), Date.now());
        this.#changed.fire([{ type: vscode.FileChangeType.Changed, uri }]);
    }

    stat(uri: vscode.Uri): vscode.FileStat {
        permissionTargetOf(uri);
        const time = this.#saved.get(uri.toString()) ?? 0;
        return { type: vscode.FileType.File, ctime: 0, mtime: time, size: 0 };
    }

    watch(): vscode.Disposable {
        return new vscode.Disposable(() => undefined);
    }

    readDirectory(): [string, vscode.FileType][] {
        return [];
    }

    createDirectory(uri: vscode.Uri): void {
        throw vscode.FileSystemError.NoPermissions(uri);
    }

    delete(uri: vscode.Uri): void {
        throw vscode.FileSystemError.NoPermissions(uri);
    }

    rename(uri: vscode.Uri): void {
        throw vscode.FileSystemError.NoPermissions(uri);
    }

    dispose(): void {
        this.#registration.dispose();
        this.#changed.dispose();
    }
}
