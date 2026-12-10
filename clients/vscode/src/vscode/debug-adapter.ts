import * as vscode from "vscode";
import { ClientDebugGateway } from "../core/debug/client-debug-gateway.js";
import type { DapMessage, DapRequest } from "../core/debug/dap-protocol.js";
import { MppDebugAdapterCore } from "../core/debug/debug-adapter-core.js";
import {
    argumentsOf,
    attachConfiguration,
    completeConfiguration,
    DEBUG_TYPE,
    launchConfiguration,
    type ActiveFile,
    type MirrorRef,
} from "../core/debug/debug-configuration.js";
import { ItemKind, itemOf } from "../core/layout.js";
import { isTestFile } from "../core/testing/test-files.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Mirror, Mirrors } from "./mirrors.js";
import { pickProject, targetOf } from "./targets.js";

function mirrorRef(mirror: Mirror): MirrorRef {
    return { root: mirror.root, connection: mirror.state.connection, project: mirror.state.project };
}

class MppDebugAdapter implements vscode.DebugAdapter {
    readonly #sent = new vscode.EventEmitter<vscode.DebugProtocolMessage>();
    readonly onDidSendMessage = this.#sent.event;
    readonly #gateway: ClientDebugGateway;
    readonly #core: MppDebugAdapterCore;

    constructor(connections: ConnectionStore) {
        this.#gateway = new ClientDebugGateway((connection, requestTimeoutMs) =>
            connections.open(connection, requestTimeoutMs),
        );
        this.#core = new MppDebugAdapterCore(this.#gateway, (message: DapMessage) => {
            this.#sent.fire(message);
        });
    }

    handleMessage(message: vscode.DebugProtocolMessage): void {
        void this.#core.handle(message as DapRequest);
    }

    dispose(): void {
        void this.#gateway.detach().catch(() => undefined);
        this.#sent.dispose();
    }
}

export class MppDebugging implements vscode.DebugAdapterDescriptorFactory, vscode.DebugConfigurationProvider {
    readonly #connections: ConnectionStore;
    readonly #mirrors: Mirrors;
    readonly #memory: vscode.Memento;

    constructor(connections: ConnectionStore, mirrors: Mirrors, memory: vscode.Memento) {
        this.#connections = connections;
        this.#mirrors = mirrors;
        this.#memory = memory;
    }

    register(): vscode.Disposable[] {
        return [
            vscode.debug.registerDebugAdapterDescriptorFactory(DEBUG_TYPE, this),
            vscode.debug.registerDebugConfigurationProvider(DEBUG_TYPE, this),
            vscode.debug.registerDebugConfigurationProvider(
                DEBUG_TYPE,
                { provideDebugConfigurations: (folder) => this.provideDebugConfigurations(folder) },
                vscode.DebugConfigurationProviderTriggerKind.Dynamic,
            ),
        ];
    }

    createDebugAdapterDescriptor(): vscode.DebugAdapterDescriptor {
        // eslint-disable-next-line @typescript-eslint/no-unsafe-class-instance-assignment
        return new vscode.DebugAdapterInlineImplementation(new MppDebugAdapter(this.#connections));
    }

    provideDebugConfigurations(folder: vscode.WorkspaceFolder | undefined): vscode.DebugConfiguration[] {
        return this.#candidates(folder).map(
            (mirror) => attachConfiguration(mirror) as unknown as vscode.DebugConfiguration,
        );
    }

    resolveDebugConfiguration(
        folder: vscode.WorkspaceFolder | undefined,
        configuration: vscode.DebugConfiguration,
    ): vscode.DebugConfiguration | undefined {
        const completed = completeConfiguration({ ...configuration }, this.#candidates(folder), this.#activeFile());
        if (typeof completed === "string") {
            void vscode.window.showErrorMessage(`MPP debugging: ${completed}`);
            return undefined;
        }
        if (completed.request === "launch" && argumentsOf(completed.args) === undefined) {
            void vscode.window.showErrorMessage("MPP debugging: args must be a JSON object");
            return undefined;
        }
        return completed as unknown as vscode.DebugConfiguration;
    }

    async debugProcedure(argument: unknown): Promise<void> {
        const target = await targetOf(argument, this.#mirrors, this.#connections);
        if (target === undefined) {
            return;
        }
        if (target.item?.kind !== ItemKind.PROCEDURE || target.mirror === undefined) {
            throw new Error("open a procedure of an MPP mirror (procedures/<name>.js) to debug it");
        }
        const name = target.item.name;
        const key = `mpp.args/${target.connection}/${target.project}/${name}`;
        const typed = await vscode.window.showInputBox({
            prompt: `Arguments for ${name} (a JSON object)`,
            value: this.#memory.get<string>(key, "{}"),
            validateInput: (value) => (argumentsOf(value) === undefined ? "must be a JSON object" : undefined),
        });
        if (typed === undefined) {
            return;
        }
        await this.#memory.update(key, typed);
        const configuration = launchConfiguration(mirrorRef(target.mirror), name, JSON.parse(typed));
        await vscode.debug.startDebugging(
            this.#folderOf(target.mirror.root),
            configuration as unknown as vscode.DebugConfiguration,
        );
    }

    async attachDebugger(node: { connection: string; project: string } | undefined): Promise<void> {
        const target = node ?? (await pickProject(this.#connections));
        if (target === undefined) {
            return;
        }
        const mirror = this.#mirrors
            .all()
            .find(
                (candidate) =>
                    candidate.state.connection === target.connection && candidate.state.project === target.project,
            );
        const configuration =
            mirror === undefined
                ? { type: DEBUG_TYPE, request: "attach", name: `Attach to ${target.project}`, ...target }
                : attachConfiguration(mirrorRef(mirror));
        await vscode.debug.startDebugging(
            mirror === undefined ? undefined : this.#folderOf(mirror.root),
            configuration as unknown as vscode.DebugConfiguration,
        );
    }

    #candidates(folder: vscode.WorkspaceFolder | undefined): MirrorRef[] {
        const all = this.#mirrors.all();
        const inFolder = folder === undefined ? all : all.filter((mirror) => mirror.root.startsWith(folder.uri.fsPath));
        return (inFolder.length === 0 ? all : inFolder).map(mirrorRef);
    }

    #activeFile(): ActiveFile | undefined {
        const uri = vscode.window.activeTextEditor?.document.uri;
        const mirror = uri === undefined ? undefined : this.#mirrors.mirrorOf(uri);
        if (uri === undefined || mirror === undefined) {
            return undefined;
        }
        const relativePath = this.#mirrors.relativePath(mirror, uri);
        const item = itemOf(relativePath);
        return {
            mirror: mirrorRef(mirror),
            procedure: item?.kind === ItemKind.PROCEDURE ? item.name : undefined,
            ...(isTestFile(relativePath) ? { testFile: relativePath } : {}),
        };
    }

    #folderOf(root: string): vscode.WorkspaceFolder | undefined {
        return vscode.workspace.getWorkspaceFolder(vscode.Uri.file(root));
    }
}
