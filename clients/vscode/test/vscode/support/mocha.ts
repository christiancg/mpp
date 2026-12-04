interface MochaGlobals {
    readonly suite: (name: string, body: () => void) => void;
    readonly suiteSetup: (body: () => Promise<void>) => void;
    readonly suiteTeardown: (body: () => Promise<void>) => void;
    readonly teardown: (body: () => Promise<void>) => void;
    readonly test: (name: string, body: () => Promise<void>) => void;
}

export const { suite, suiteSetup, suiteTeardown, teardown, test } = globalThis as unknown as MochaGlobals;
