import { readdir } from "node:fs/promises";
import { join, relative, sep } from "node:path";
import type { MppClient } from "mpp-client";
import * as vscode from "vscode";
import { ClientGateway } from "../core/catalogue.js";
import type { ProjectGateway } from "../core/gateway.js";
import { withIndexDrops } from "../core/indexes.js";
import { prepareJsProject } from "../core/js-project.js";
import { writeArgsTypes } from "../core/procedure-args.js";
import { writeResourceTypes } from "../core/resource-types.js";
import { ItemKind, normalizePath } from "../core/layout.js";
import {
    changesSharedModules,
    hasLocalChanges,
    pullPlan,
    pushPlan,
    type Entry,
    type PullPlan,
    type PushPlan,
} from "../core/plans.js";
import { isAdmin } from "../core/permissions.js";
import { SerialQueue } from "../core/serial-queue.js";
import { readLocal, writeLocal } from "../core/local.js";
import { readState, sha256, updateState, writeState, type MirrorState, type Version } from "../core/state.js";
import {
    inspect,
    inspectOne,
    overwrite,
    pull,
    push,
    takeServerVersion,
    type PullResult,
    type PushResult,
} from "../core/sync.js";
import type { ConnectionStore } from "./connection-store.js";

export interface Mirror {
    readonly root: string;
    state: MirrorState;
}

export interface PullReport extends PullResult {
    readonly plan: PullPlan;
}

export interface PushReport extends PushResult {
    readonly plan: PushPlan;
}

const CASE_INSENSITIVE = process.platform === "darwin" || process.platform === "win32";

export class Mirrors implements vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #declarationsFolder: string;
    readonly #mirrors = new Map<string, Mirror>();
    readonly #queue = new SerialQueue();
    readonly #changed = new vscode.EventEmitter<Mirror | undefined>();
    readonly onDidChange = this.#changed.event;

    constructor(connections: ConnectionStore, declarationsFolder: string) {
        this.#connections = connections;
        this.#declarationsFolder = declarationsFolder;
    }

    all(): readonly Mirror[] {
        return [...this.#mirrors.values()];
    }

    async discover(): Promise<string[]> {
        const found = new Map<string, Mirror>();
        const problems: string[] = [];
        for (const folder of vscode.workspace.workspaceFolders ?? []) {
            const root = folder.uri.fsPath;
            await this.#adopt(found, problems, root);
            const children = await readdir(root, { withFileTypes: true }).catch(() => []);
            for (const child of children.filter((entry) => entry.isDirectory() && !entry.name.startsWith("."))) {
                await this.#adopt(found, problems, join(root, child.name));
            }
        }
        this.#mirrors.clear();
        found.forEach((mirror, root) => this.#mirrors.set(root, mirror));
        await vscode.commands.executeCommand("setContext", "mpp.hasMirror", this.#mirrors.size > 0);
        this.#changed.fire(undefined);
        return problems;
    }

    mirrorOf(uri: vscode.Uri): Mirror | undefined {
        if (uri.scheme !== "file") {
            return undefined;
        }
        return this.all().find((mirror) => uri.fsPath === mirror.root || uri.fsPath.startsWith(mirror.root + sep));
    }

    relativePath(mirror: Mirror, uri: vscode.Uri): string {
        return normalizePath(relative(mirror.root, uri.fsPath));
    }

    uriOf(mirror: Mirror, path: string): vscode.Uri {
        return vscode.Uri.file(join(mirror.root, ...path.split("/")));
    }

    of(connection: string, project: string): Mirror | undefined {
        return this.all().find((mirror) => mirror.state.connection === connection && mirror.state.project === project);
    }

    async pick(uri?: vscode.Uri): Promise<Mirror | undefined> {
        const target = uri ?? vscode.window.activeTextEditor?.document.uri;
        const owning = target === undefined ? undefined : this.mirrorOf(target);
        if (owning !== undefined || this.#mirrors.size === 0) {
            return owning;
        }
        if (this.#mirrors.size === 1) {
            return this.all()[0];
        }
        const chosen = await vscode.window.showQuickPick(
            this.all().map((mirror) => ({
                label: `${mirror.state.project}@${mirror.state.connection}`,
                description: mirror.root,
                mirror,
            })),
            { placeHolder: "Which mirror?" },
        );
        return chosen?.mirror;
    }

    async create(root: string, connection: string, project: string): Promise<Mirror> {
        const existing = await readState(root);
        if (existing !== undefined && (existing.connection !== connection || existing.project !== project)) {
            throw new Error(`${root} already mirrors ${existing.project}@${existing.connection}`);
        }
        const state = existing ?? { connection, project, items: {} };
        await writeState(root, state);
        await prepareJsProject(root, this.#declarationsFolder);
        await writeArgsTypes(root);
        await writeResourceTypes(root);
        const mirror = { root, state };
        this.#mirrors.set(root, mirror);
        await vscode.commands.executeCommand("setContext", "mpp.hasMirror", true);
        return mirror;
    }

    inspect(mirror: Mirror): Promise<Entry[]> {
        return this.#run(mirror, (gateway) => inspect(mirror.root, mirror.state, gateway));
    }

    async hasLocalChanges(mirror: Mirror): Promise<boolean> {
        return hasLocalChanges(await this.inspect(mirror));
    }

    pull(mirror: Mirror, only?: ReadonlySet<string>): Promise<PullReport> {
        return this.#run(mirror, async (gateway, client) => {
            const entries = await inspect(mirror.root, mirror.state, gateway);
            const writableShared = entries.some((entry) => entry.item.kind === ItemKind.SHARED_MODULE)
                ? await isAdmin(client)
                : false;
            const plan = pullPlan(entries, {
                caseInsensitive: CASE_INSENSITIVE,
                writableShared,
                ...(only === undefined ? {} : { only }),
            });
            return {
                ...(await this.#settle(mirror, pull(mirror.root, mirror.state, gateway, plan, writableShared))),
                plan,
            };
        });
    }

    planPush(mirror: Mirror, only?: ReadonlySet<string>): Promise<PushPlan> {
        return this.#run(mirror, async (gateway, client) => {
            const entries = await inspect(mirror.root, mirror.state, gateway);
            const writableShared = await Mirrors.#writesShared(entries, client);
            return withIndexDrops(
                mirror.root,
                pushPlan(entries, { allowDeletes: true, writableShared, ...(only === undefined ? {} : { only }) }),
            );
        });
    }

    pushPlanned(mirror: Mirror, plan: PushPlan): Promise<PushReport> {
        return this.#run(mirror, async (gateway) => ({
            ...(await this.#settle(mirror, push(mirror.root, mirror.state, gateway, plan))),
            plan,
        }));
    }

    pushPath(mirror: Mirror, path: string): Promise<PushReport> {
        return this.#run(mirror, async (gateway, client) => {
            const entry = await inspectOne(mirror.root, mirror.state, gateway, path);
            const entries = entry === undefined ? [] : [entry];
            const plan = pushPlan(entries, { writableShared: await Mirrors.#writesShared(entries, client) });
            return { ...(await this.#settle(mirror, push(mirror.root, mirror.state, gateway, plan))), plan };
        });
    }

    entryOf(mirror: Mirror, path: string): Promise<Entry | undefined> {
        return this.#run(mirror, (gateway) => inspectOne(mirror.root, mirror.state, gateway, path));
    }

    overwrite(mirror: Mirror, entry: Entry): Promise<PushResult> {
        return this.#run(mirror, (gateway) =>
            this.#settle(mirror, overwrite(mirror.root, mirror.state, gateway, entry)),
        );
    }

    takeServerVersion(mirror: Mirror, entry: Entry): Promise<PullResult> {
        return this.#run(mirror, (gateway) =>
            this.#settle(mirror, takeServerVersion(mirror.root, mirror.state, gateway, entry)),
        );
    }

    track(mirror: Mirror, path: string, content: Uint8Array, version: Version): Promise<void> {
        return this.#queue.run(mirror.root, async () => {
            await writeLocal(mirror.root, path, content);
            mirror.state = await updateState(
                mirror.root,
                mirror.state,
                new Map([[path, { version, hash: sha256(content) }]]),
            );
            this.#changed.fire(mirror);
        });
    }

    async isSynced(mirror: Mirror, path: string): Promise<boolean> {
        mirror.state = (await readState(mirror.root)) ?? mirror.state;
        const base = mirror.state.items[path];
        const content = await readLocal(mirror.root, path).catch(() => undefined);
        return base !== undefined && content !== undefined && sha256(content) === base.hash;
    }

    dispose(): void {
        this.#changed.dispose();
    }

    async #settle<R extends { readonly state: MirrorState }>(mirror: Mirror, running: Promise<R>): Promise<R> {
        try {
            const result = await running;
            mirror.state = result.state;
            return result;
        } finally {
            mirror.state = (await readState(mirror.root)) ?? mirror.state;
            this.#changed.fire(mirror);
        }
    }

    #run<V>(mirror: Mirror, action: (gateway: ProjectGateway, client: MppClient) => Promise<V>): Promise<V> {
        return this.#queue.run(mirror.root, async () => {
            mirror.state = (await readState(mirror.root)) ?? mirror.state;
            return this.#connections.use(mirror.state.connection, (client) =>
                action(ClientGateway.of(client, mirror.state.project), client),
            );
        });
    }

    static async #writesShared(entries: readonly Entry[], client: MppClient): Promise<boolean> {
        return changesSharedModules(entries) && isAdmin(client);
    }

    async #adopt(found: Map<string, Mirror>, problems: string[], root: string): Promise<void> {
        try {
            const state = await readState(root);
            if (state === undefined) {
                return;
            }
            found.set(root, { root, state });
            await prepareJsProject(root, this.#declarationsFolder);
            await writeArgsTypes(root);
            await writeResourceTypes(root);
        } catch (failure) {
            problems.push(failure instanceof Error ? failure.message : String(failure));
        }
    }
}
