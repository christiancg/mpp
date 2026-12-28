import { AuthenticationError, ConnectionLostError } from "mpp-client";

export interface Closeable {
    close(): Promise<void>;
}

export type Connector<C extends Closeable> = (name: string) => Promise<C>;
export type OpenListener = (name: string) => void;

export class Sessions<C extends Closeable> {
    readonly #connect: Connector<C>;
    readonly #opened: OpenListener;
    readonly #clients = new Map<string, Promise<C>>();

    constructor(connect: Connector<C>, opened: OpenListener = () => undefined) {
        this.#connect = connect;
        this.#opened = opened;
    }

    clientFor(name: string): Promise<C> {
        const existing = this.#clients.get(name);
        if (existing !== undefined) {
            return existing;
        }
        const connecting = this.#connect(name);
        this.#clients.set(name, connecting);
        connecting.then(
            () => {
                if (this.#clients.get(name) === connecting) {
                    this.#opened(name);
                }
            },
            () => {
                if (this.#clients.get(name) === connecting) {
                    this.#clients.delete(name);
                }
            },
        );
        return connecting;
    }

    isOpen(name: string): boolean {
        return this.#clients.has(name);
    }

    async use<V>(name: string, action: (client: C) => Promise<V>): Promise<V> {
        const client = await this.clientFor(name);
        try {
            return await action(client);
        } catch (failure) {
            if (failure instanceof ConnectionLostError || failure instanceof AuthenticationError) {
                await this.drop(name);
            }
            throw failure;
        }
    }

    async drop(name: string): Promise<void> {
        const existing = this.#clients.get(name);
        this.#clients.delete(name);
        await existing?.then((client) => client.close()).catch(() => undefined);
    }

    async closeAll(): Promise<void> {
        await Promise.all([...this.#clients.keys()].map((name) => this.drop(name)));
    }
}
