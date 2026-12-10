import type { FileOutcome } from "../testing/runner.js";

interface Slot {
    readonly promise: Promise<FileOutcome>;
    readonly resolve: (outcome: FileOutcome) => void;
    settled: boolean;
}

export class LaunchOutcomes {
    readonly #slots = new Map<string, Slot>();

    expect(launchId: string): Promise<FileOutcome> {
        return this.#slot(launchId).promise;
    }

    settle(launchId: string | undefined, outcome: FileOutcome): boolean {
        if (launchId === undefined) {
            return false;
        }
        const slot = this.#slot(launchId);
        if (slot.settled) {
            return false;
        }
        slot.settled = true;
        slot.resolve(outcome);
        return true;
    }

    forget(launchId: string): void {
        this.#slots.delete(launchId);
    }

    #slot(launchId: string): Slot {
        const known = this.#slots.get(launchId);
        if (known !== undefined) {
            return known;
        }
        let resolve: (outcome: FileOutcome) => void = () => undefined;
        const promise = new Promise<FileOutcome>((done) => {
            resolve = done;
        });
        const slot = { promise, resolve, settled: false };
        this.#slots.set(launchId, slot);
        return slot;
    }
}

export const LAUNCH_OUTCOMES = new LaunchOutcomes();
