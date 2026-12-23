import type { Subscription } from "mpp-client";
import type * as vscode from "vscode";
import type { BrowseForm } from "../core/browser-messages.js";
import { filtered } from "../core/document-query.js";
import type { ConnectionStore } from "./connection-store.js";
import type { BrowserTarget } from "./document-browser.js";

export const LIVE_SETTLE_MS = 250;

export interface LiveListener {
    readonly onChange: () => Promise<void>;
    readonly onStopped: (reason: string) => Promise<void>;
}

interface Following {
    readonly token: object;
    readonly subscription: Subscription;
    timer: NodeJS.Timeout | undefined;
}

export class BrowserLive implements vscode.Disposable {
    readonly #connections: ConnectionStore;
    readonly #following = new Map<string, Following>();
    readonly #latest = new Map<string, object>();

    constructor(connections: ConnectionStore) {
        this.#connections = connections;
    }

    keys(): string[] {
        return [...this.#following.keys()];
    }

    isFollowing(key: string): boolean {
        return this.#following.has(key);
    }

    async follow(key: string, target: BrowserTarget, form: BrowseForm, listener: LiveListener): Promise<void> {
        const token = {};
        this.#latest.set(key, token);
        await this.#close(key);
        const subscription = await this.#connections.use(target.connection, (client) => {
            const collection = client.project(target.project).collection(target.collection);
            return collection.listen(filtered(collection.query(), form), {
                onUpdate: (update) => {
                    if (!update.initial && this.#isCurrent(key, token)) {
                        this.#settle(key, listener);
                    }
                },
                onEnded: async (reason) => {
                    if (this.#isCurrent(key, token)) {
                        this.#forget(key);
                        await listener.onStopped(reason.message);
                    }
                },
                onError: async (failure) => {
                    if (this.#isCurrent(key, token)) {
                        await this.#close(key);
                        await listener.onStopped(failure instanceof Error ? failure.message : String(failure));
                    }
                },
            });
        });
        if (this.#latest.get(key) !== token) {
            await subscription.close();
            return;
        }
        this.#following.set(key, { token, subscription, timer: undefined });
    }

    async stop(key: string): Promise<void> {
        this.#latest.delete(key);
        await this.#close(key);
    }

    dispose(): void {
        [...this.#following.keys()].forEach((key) => {
            void this.stop(key);
        });
    }

    async #close(key: string): Promise<void> {
        const following = this.#forget(key);
        await following?.subscription.close();
    }

    #isCurrent(key: string, token: object): boolean {
        return this.#following.get(key)?.token === token;
    }

    #settle(key: string, listener: LiveListener): void {
        const following = this.#following.get(key);
        if (following === undefined) {
            return;
        }
        clearTimeout(following.timer);
        following.timer = setTimeout(() => {
            following.timer = undefined;
            void listener.onChange();
        }, LIVE_SETTLE_MS);
    }

    #forget(key: string): Following | undefined {
        const following = this.#following.get(key);
        clearTimeout(following?.timer);
        this.#following.delete(key);
        return following;
    }
}
