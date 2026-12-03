export class SerialQueue {
    readonly #tails = new Map<string, Promise<unknown>>();

    run<V>(key: string, task: () => Promise<V>): Promise<V> {
        const previous = this.#tails.get(key) ?? Promise.resolve();
        const next = previous.then(task, task);
        const tail = next.catch(() => undefined);
        this.#tails.set(key, tail);
        void tail.then(() => {
            if (this.#tails.get(key) === tail) {
                this.#tails.delete(key);
            }
        });
        return next;
    }
}
