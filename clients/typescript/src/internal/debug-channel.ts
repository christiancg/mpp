import type { DebugEvent } from "../debug/types.js";
import { DebugSessionEndedError, type MppError } from "../errors/errors.js";
import { debugEvent } from "./debug-replies.js";
import { isDebugSessionEnd } from "./frame-router.js";
import { check, raiseAs } from "./response-decoder.js";
import type { JsonObject } from "./values-codec.js";
import type { WireConnection } from "./wire-connection.js";

export interface DebugTransport {
    readonly isOpen: boolean;
    request(frame: JsonObject): Promise<JsonObject>;
    detach(frame: JsonObject): Promise<void>;
}

export interface DebugSink {
    event(event: DebugEvent): void | Promise<void>;
    ended(reason: MppError | undefined): void | Promise<void>;
}

export class DebugChannel implements DebugTransport {
    readonly #connection: WireConnection;
    readonly #requestTimeoutMs: number;
    #sink: DebugSink | undefined;
    #tail: Promise<void>;
    #open: () => void = () => undefined;
    #closing = false;
    #notified = false;

    constructor(connection: WireConnection, requestTimeoutMs: number, onLost: (channel: DebugChannel) => void) {
        this.#connection = connection;
        this.#requestTimeoutMs = requestTimeoutMs;
        this.#tail = new Promise((resolve) => {
            this.#open = resolve;
        });
        connection.hold(true);
        connection.onPush((frame) => {
            this.#dispatch(() => this.#deliver(frame));
        });
        connection.onClose((cause) => {
            const reason = this.#closing ? undefined : cause;
            this.#dispatch(() => this.#finish(reason));
            onLost(this);
        });
    }

    get isOpen(): boolean {
        return !this.#closing && this.#connection.isOpen;
    }

    async request(frame: JsonObject): Promise<JsonObject> {
        return check(await this.#connection.request(frame, this.#requestTimeoutMs));
    }

    start(sink: DebugSink): void {
        this.#sink = sink;
        this.#open();
    }

    abandon(): void {
        this.#closing = true;
        this.#open();
        this.#connection.close();
    }

    async detach(frame: JsonObject): Promise<void> {
        if (!this.isOpen) {
            return;
        }
        try {
            await this.request(frame);
        } finally {
            await this.close();
        }
    }

    async close(): Promise<void> {
        this.#closing = true;
        await this.#connection.closeGracefully(this.#requestTimeoutMs);
    }

    #dispatch(task: () => void | Promise<void>): void {
        this.#tail = this.#tail.then(task).catch(() => undefined);
    }

    async #deliver(frame: JsonObject): Promise<void> {
        if (isDebugSessionEnd(frame)) {
            const reason = raiseAs(frame, DebugSessionEndedError);
            await this.#finish(reason);
            this.#closing = true;
            this.#connection.close(reason);
            return;
        }
        const event = debugEvent(frame);
        if (event !== undefined && !this.#notified) {
            await this.#sink?.event(event);
        }
    }

    async #finish(reason: MppError | undefined): Promise<void> {
        if (this.#notified || this.#sink === undefined) {
            return;
        }
        this.#notified = true;
        await this.#sink.ended(reason);
    }
}
