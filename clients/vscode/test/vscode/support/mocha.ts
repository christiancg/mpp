type TestFunction = (name: string, body: () => Promise<void>) => void;

interface MochaGlobals {
    readonly suite: (name: string, body: () => void) => void;
    readonly suiteSetup: (body: () => Promise<void>) => void;
    readonly suiteTeardown: (body: () => Promise<void>) => void;
    readonly teardown: (body: () => Promise<void>) => void;
    readonly test: TestFunction & { readonly skip: TestFunction };
}

export const { suite, suiteSetup, suiteTeardown, teardown, test } = globalThis as unknown as MochaGlobals;
