import type { Thread } from "./dap-protocol.js";

export class ThreadIds {
    readonly #byRun = new Map<string, Thread>();
    readonly #runs = new Map<number, string>();
    #next = 1;

    threadOf(runId: string): number | undefined {
        return this.#byRun.get(runId)?.id;
    }

    idOf(runId: string, name: string): number {
        const known = this.#byRun.get(runId);
        if (known !== undefined) {
            return known.id;
        }
        const thread = { id: this.#next++, name };
        this.#byRun.set(runId, thread);
        this.#runs.set(thread.id, runId);
        return thread.id;
    }

    runOf(threadId: number): string | undefined {
        return this.#runs.get(threadId);
    }

    forget(runId: string): number | undefined {
        const thread = this.#byRun.get(runId);
        if (thread === undefined) {
            return undefined;
        }
        this.#byRun.delete(runId);
        this.#runs.delete(thread.id);
        return thread.id;
    }

    threads(): Thread[] {
        return [...this.#byRun.values()];
    }
}
