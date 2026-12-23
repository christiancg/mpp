import { nodeStatsLines, projectStatsLines } from "../core/stats.js";
import { serverInfoLines } from "../core/server-info.js";
import type { ConnectionStore } from "./connection-store.js";
import type { Output } from "./output.js";
import { pickConnection, pickProject } from "./targets.js";

export interface StatsConnection {
    readonly connection: string;
}

export interface StatsProject {
    readonly connection: string;
    readonly project: string;
}

function indented(lines: readonly string[]): string[] {
    return lines.map((line) => `  ${line}`);
}

export class StatsCommands {
    readonly #connections: ConnectionStore;
    readonly #output: Output;

    constructor(connections: ConnectionStore, output: Output) {
        this.#connections = connections;
        this.#output = output;
    }

    async showServerInfo(node: StatsConnection | undefined): Promise<void> {
        const connection = node?.connection ?? (await pickConnection(this.#connections));
        if (connection === undefined) {
            return;
        }
        const info = await this.#connections.serverInfo(connection);
        const stats = await this.#connections.use(connection, (client) => client.projectStats());
        this.#output.show(
            [`${connection}:`, ...indented(serverInfoLines(info.raw)), ...indented(nodeStatsLines(stats))].join("\n"),
        );
    }

    async showProjectStats(node: StatsProject | undefined): Promise<void> {
        const target = node ?? (await pickProject(this.#connections));
        if (target === undefined) {
            return;
        }
        const stats = await this.#connections.use(target.connection, (client) =>
            client.project(target.project).stats(),
        );
        const lines = projectStatsLines(stats, target.project);
        if (lines === undefined) {
            throw new Error(`${target.project} is not a project you can see on ${target.connection}`);
        }
        this.#output.show([`${target.project}@${target.connection}:`, ...indented(lines)].join("\n"));
    }
}
