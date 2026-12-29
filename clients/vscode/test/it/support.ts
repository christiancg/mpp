import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { MppClient, type ClientSettings } from "mpp-client";
import { afterAll, beforeAll } from "vitest";
import { ADMIN, PASSWORD, ServerProcess } from "../../../typescript/test/support/server-process.js";
import { ClientGateway } from "../../src/core/catalogue.js";
import { writeLocal } from "../../src/core/local.js";
import { pullPlan, pushPlan } from "../../src/core/plans.js";
import type { MirrorState } from "../../src/core/state.js";
import { inspect, pull, push, type PullResult, type PushResult } from "../../src/core/sync.js";

export { ADMIN, PASSWORD };

export interface ServerIt {
    readonly server: ServerProcess;
    readonly client: MppClient;
    settings(overrides?: ClientSettings): ClientSettings;
}

export async function eventually<V>(attempt: () => Promise<V>, done: (value: V) => boolean): Promise<V> {
    const deadline = Date.now() + 20_000;
    let last = await attempt();
    while (!done(last) && Date.now() < deadline) {
        await new Promise((resolve) => setTimeout(resolve, 100));
        last = await attempt();
    }
    return last;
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

export function serverIt(config: () => Promise<Record<string, string>> = () => Promise.resolve({})): ServerIt {
    let server: ServerProcess | undefined;
    let client: MppClient | undefined;
    const settingsOf = (running: ServerProcess, overrides: ClientSettings = {}): ClientSettings => ({
        hosts: [{ host: "localhost", port: running.port }],
        credentials: { username: ADMIN, password: PASSWORD },
        requestTimeoutMs: 60_000,
        ...overrides,
    });
    beforeAll(async () => {
        server = await ServerProcess.start(await config());
        client = await MppClient.connect(settingsOf(server));
    });
    afterAll(async () => {
        await client?.close();
        await server?.stop();
    });
    return {
        get server(): ServerProcess {
            if (server === undefined) {
                throw new Error("the server is not started");
            }
            return server;
        },
        get client(): MppClient {
            if (client === undefined) {
                throw new Error("the client is not connected");
            }
            return client;
        },
        settings(overrides: ClientSettings = {}): ClientSettings {
            return settingsOf(this.server, overrides);
        },
    };
}

export class MirrorHarness {
    readonly root = mkdtempSync(join(tmpdir(), "mpp-vscode-it-"));
    readonly gateway: ClientGateway;
    state: MirrorState;

    constructor(client: MppClient, project: string) {
        this.gateway = ClientGateway.of(client, project);
        this.state = { connection: "it", project, items: {} };
    }

    read(path: string): string {
        return readFileSync(join(this.root, path), "utf8");
    }

    async write(path: string, text: string | Uint8Array): Promise<void> {
        await writeLocal(this.root, path, typeof text === "string" ? new TextEncoder().encode(text) : text);
    }

    async pull(only?: ReadonlySet<string>): Promise<PullResult & { conflicts: readonly string[] }> {
        const plan = pullPlan(await inspect(this.root, this.state, this.gateway), only === undefined ? {} : { only });
        const result = await pull(this.root, this.state, this.gateway, plan);
        this.state = result.state;
        return { ...result, conflicts: plan.conflicts.map((entry) => entry.path) };
    }

    async push(allowDeletes = false, writableShared = false): Promise<PushResult & { conflicts: readonly string[] }> {
        const plan = pushPlan(await inspect(this.root, this.state, this.gateway), { allowDeletes, writableShared });
        const result = await push(this.root, this.state, this.gateway, plan);
        this.state = result.state;
        return { ...result, conflicts: plan.conflicts.map((entry) => entry.path) };
    }

    dispose(): void {
        rmSync(this.root, { recursive: true, force: true });
    }
}
