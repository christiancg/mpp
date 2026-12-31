import { DebugSession } from "../debug/debug-session.js";
import type { DebugOptions } from "../debug/types.js";
import type { ConnectionFactory } from "./connection-factory.js";
import { DebugChannel } from "./debug-channel.js";
import { nodeIdsOf } from "./debug-replies.js";
import { DebugRequestEncoder } from "./debug-request-encoder.js";
import { textOf } from "./response-decoder.js";
import type { JsonObject } from "./values-codec.js";

export class Debuggers {
    readonly #factory: ConnectionFactory;
    readonly #requestTimeoutMs: number;
    readonly #encoder = new DebugRequestEncoder();
    readonly #channels = new Set<DebugChannel>();

    constructor(factory: ConnectionFactory, requestTimeoutMs: number) {
        this.#factory = factory;
        this.#requestTimeoutMs = requestTimeoutMs;
    }

    async attach(project: string, options: DebugOptions): Promise<DebugSession> {
        const channel = new DebugChannel(await this.#factory.open(), this.#requestTimeoutMs, (lost) => {
            this.#channels.delete(lost);
        });
        this.#channels.add(channel);
        let reply: JsonObject;
        try {
            reply = await channel.request(this.#encoder.attach(project, options));
        } catch (error) {
            this.#channels.delete(channel);
            channel.abandon();
            throw error;
        }
        const session = new DebugSession(
            channel,
            this.#encoder,
            project,
            textOf(reply.sessionId) ?? "",
            nodeIdsOf(reply),
        );
        channel.start({
            event: (event) => options.onEvent?.(event, session),
            ended: (reason) => options.onEnded?.(reason),
        });
        return session;
    }

    async close(): Promise<void> {
        const channels = [...this.#channels];
        this.#channels.clear();
        await Promise.all(channels.map((channel) => channel.close()));
    }
}
