import { strict as assert } from "node:assert";
import { mkdirSync } from "node:fs";
import { createServer } from "node:net";
import { join } from "node:path";
import { MppClient, type Document } from "mpp-client";
import * as vscode from "vscode";
import { ADMIN, PASSWORD, ServerProcess } from "../../../../typescript/test/support/server-process.js";
import type { MppApi } from "../../../src/extension.js";
import { DapLog, failureOf, until } from "./dap.js";
import { PROCEDURE_NAMES, SOURCES, type SourceName } from "./sources.js";

export { ADMIN, PASSWORD, ServerProcess };

export interface Connection {
    readonly name: string;
    readonly host: string;
    readonly port: number;
    readonly username: string;
    readonly tls?: boolean;
    readonly insecure?: boolean;
}

export interface WorldOptions {
    readonly connection: string;
    readonly projects: readonly string[];
    readonly sources: readonly SourceName[];
    readonly collections?: readonly string[];
    readonly server?: Readonly<Record<string, string>>;
    readonly http?: boolean;
}

export function freePort(): Promise<number> {
    return new Promise((resolve, reject) => {
        const probe = createServer();
        probe.once("error", reject);
        probe.listen(0, "127.0.0.1", () => {
            const address = probe.address();
            const port = typeof address === "object" && address !== null ? address.port : 0;
            probe.close(() => {
                resolve(port);
            });
        });
    });
}

export async function distinctFreePorts(count: number): Promise<number[]> {
    const ports = new Set<number>();
    while (ports.size < count) {
        ports.add(await freePort());
    }
    return [...ports];
}

export function connect(port: number, username = ADMIN, password = PASSWORD): Promise<MppClient> {
    return MppClient.connect({ hosts: [{ host: "localhost", port }], credentials: { username, password } });
}

export class DebugWorld {
    readonly options: WorldOptions;
    readonly live = new Set<vscode.DebugSession>();
    readonly #disposables: { dispose(): unknown }[] = [];
    #connections: Connection[] = [];
    #server: ServerProcess | undefined;
    #client: MppClient | undefined;
    #api: MppApi | undefined;
    #log: DapLog | undefined;
    #workspace = "";
    #httpPort = 0;

    constructor(options: WorldOptions) {
        this.options = options;
    }

    get server(): ServerProcess {
        assert.ok(this.#server);
        return this.#server;
    }

    get client(): MppClient {
        assert.ok(this.#client);
        return this.#client;
    }

    get api(): MppApi {
        assert.ok(this.#api);
        return this.#api;
    }

    get log(): DapLog {
        assert.ok(this.#log);
        return this.#log;
    }

    get httpPort(): number {
        assert.ok(this.#httpPort > 0);
        return this.#httpPort;
    }

    get project(): string {
        const [first] = this.options.projects;
        assert.ok(first);
        return first;
    }

    async setUp(): Promise<void> {
        this.#log = new DapLog();
        this.#disposables.push(
            this.#log,
            vscode.debug.onDidStartDebugSession((session) => {
                if (session.type === "mpp") {
                    this.live.add(session);
                }
            }),
            vscode.debug.onDidTerminateDebugSession((session) => {
                this.live.delete(session);
            }),
        );
        const extension = vscode.extensions.getExtension<MppApi>("christiancg.mpp-vscode");
        assert.ok(extension, "the extension is installed");
        this.#api = await extension.activate();
        this.#workspace = vscode.workspace.workspaceFolders?.[0]?.uri.fsPath ?? "";
        this.#httpPort = this.options.http === true ? await freePort() : 0;
        this.#server = await ServerProcess.start({ ...this.options.server, httpPort: String(this.#httpPort) });
        this.#client = await connect(this.server.port);
        for (const project of this.options.projects) {
            await this.seed(this.client, project);
        }
        await this.addConnection(
            { name: this.options.connection, host: "localhost", port: this.server.port, username: ADMIN },
            PASSWORD,
        );
        for (const project of this.options.projects) {
            await this.mirror(this.options.connection, project);
        }
        await vscode.commands.executeCommand("workbench.view.debug");
    }

    async seed(client: MppClient, project: string): Promise<void> {
        await client.project(project).create();
        for (const source of this.options.sources) {
            await client.project(project).procedures().save({ name: PROCEDURE_NAMES[source], source: SOURCES[source] });
        }
        for (const collection of this.options.collections ?? []) {
            await client.project(project).collection(collection).create();
        }
    }

    async cleanUp(): Promise<void> {
        await this.stopAll().catch(() => undefined);
        for (const run of await this.client.admin().scriptRuns().list()) {
            await this.client
                .admin()
                .scriptRuns()
                .cancel(run.runId)
                .catch(() => undefined);
        }
    }

    async tearDown(): Promise<void> {
        await this.stopAll().catch(() => undefined);
        this.#connections = [];
        await vscode.workspace
            .getConfiguration("mpp")
            .update("connections", undefined, vscode.ConfigurationTarget.Global);
        await this.#client?.close();
        await this.#server?.stop();
        for (const disposable of this.#disposables) {
            disposable.dispose();
        }
    }

    rootOf(project: string): string {
        return join(this.#workspace, project);
    }

    pathOf(project: string, name: string): string {
        return join(this.rootOf(project), "procedures", `${name}.js`);
    }

    file(name: string, project = this.project): vscode.Uri {
        return vscode.Uri.file(this.pathOf(project, name));
    }

    at(name: string, line: number, extra: { condition?: string; hit?: string; log?: string; project?: string } = {}) {
        return new vscode.SourceBreakpoint(
            new vscode.Location(this.file(name, extra.project), new vscode.Position(line - 1, 0)),
            true,
            extra.condition,
            extra.hit,
            extra.log,
        );
    }

    call(name: string, args: Document = {}, project = this.project) {
        return this.client.project(project).procedures().call(name, args);
    }

    async addConnection(connection: Connection, password: string): Promise<void> {
        this.#connections = [...this.#connections.filter((c) => c.name !== connection.name), connection];
        await vscode.workspace
            .getConfiguration("mpp")
            .update("connections", this.#connections, vscode.ConfigurationTarget.Global);
        await this.api.connections.rememberPassword(connection.name, password);
    }

    async mirror(connection: string, project: string): Promise<void> {
        mkdirSync(this.rootOf(project), { recursive: true });
        await this.api.mirrors.create(this.rootOf(project), connection, project);
        await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(this.rootOf(project)));
    }

    #configuration(configuration: Record<string, unknown>): vscode.DebugConfiguration {
        return {
            type: "mpp",
            request: "attach",
            name: "attach",
            connection: this.options.connection,
            project: this.project,
            root: this.rootOf(this.project),
            ...configuration,
        };
    }

    async start(configuration: Record<string, unknown> = {}): Promise<vscode.DebugSession> {
        const resolved = this.#configuration(configuration);
        const before = new Set(this.live);
        const started = await vscode.debug.startDebugging(vscode.workspace.workspaceFolders?.[0], resolved);
        assert.ok(started, `${resolved.name} started`);
        const session = await until(
            () => [...this.live].find((s) => !before.has(s) && s.name === resolved.name),
            (s) => s !== undefined,
            `the ${resolved.name} session`,
        );
        assert.ok(session);
        return session;
    }

    refused(configuration: Record<string, unknown>): Promise<string> {
        return failureOf(
            vscode.debug.startDebugging(vscode.workspace.workspaceFolders?.[0], this.#configuration(configuration)),
        ).then((message) => message.replace(/^(DialogService: refused to show dialog in tests\. Contents: )+/, ""));
    }

    async awaitEnded(what: string, ms = 20_000): Promise<void> {
        await until(
            () => this.live.size,
            (size) => size === 0,
            what,
            ms,
        );
    }

    async stopAll(): Promise<void> {
        vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
        await vscode.debug.stopDebugging();
        await this.awaitEnded("every session to end");
    }
}
