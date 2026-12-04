export interface FrameHandle {
    readonly runId: string;
    readonly frameId: number;
}

export interface VariablesHandle {
    readonly runId: string;
    readonly reference: number;
}

export class RunHandles {
    readonly #frames = new Map<number, FrameHandle>();
    readonly #variables = new Map<number, VariablesHandle>();
    #next = 1;

    frame(runId: string, frameId: number): number {
        const id = this.#next++;
        this.#frames.set(id, { runId, frameId });
        return id;
    }

    frameOf(id: number): FrameHandle | undefined {
        return this.#frames.get(id);
    }

    variables(runId: string, reference: number): number {
        if (reference === 0) {
            return 0;
        }
        const id = this.#next++;
        this.#variables.set(id, { runId, reference });
        return id;
    }

    variablesOf(id: number): VariablesHandle | undefined {
        return this.#variables.get(id);
    }

    release(runId: string): void {
        for (const [id, handle] of this.#frames) {
            if (handle.runId === runId) {
                this.#frames.delete(id);
            }
        }
        for (const [id, handle] of this.#variables) {
            if (handle.runId === runId) {
                this.#variables.delete(id);
            }
        }
    }
}
