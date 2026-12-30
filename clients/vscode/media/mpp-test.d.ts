/// <reference lib="dom" />

declare function mppAssert(value: unknown, message?: string | Error): asserts value;

declare namespace mppAssert {
    type Message = string | Error | ((actual: unknown, expected: unknown) => string);
    type Validation =
        | RegExp
        | (new (...args: any[]) => object)
        | ((thrown: unknown) => boolean)
        | Readonly<Record<string, unknown>>
        | Error;
    interface AssertionErrorOptions {
        message?: string;
        actual?: unknown;
        expected?: unknown;
        operator?: string;
        stackStartFn?: (...args: any[]) => unknown;
    }
    class AssertionError extends Error {
        constructor(options: AssertionErrorOptions);
        actual: unknown;
        expected: unknown;
        operator: string;
        generatedMessage: boolean;
        code: "ERR_ASSERTION";
    }
    function ok(value: unknown, message?: Message): asserts value;
    function equal(actual: unknown, expected: unknown, message?: Message): void;
    function notEqual(actual: unknown, expected: unknown, message?: Message): void;
    function deepEqual(actual: unknown, expected: unknown, message?: Message): void;
    function notDeepEqual(actual: unknown, expected: unknown, message?: Message): void;
    function strictEqual<T>(actual: unknown, expected: T, message?: Message): asserts actual is T;
    function notStrictEqual(actual: unknown, expected: unknown, message?: Message): void;
    function deepStrictEqual<T>(actual: unknown, expected: T, message?: Message): asserts actual is T;
    function notDeepStrictEqual(actual: unknown, expected: unknown, message?: Message): void;
    function partialDeepStrictEqual(actual: unknown, expected: unknown, message?: Message): void;
    function throws(block: () => unknown, message?: Message): void;
    function throws(block: () => unknown, error: Validation, message?: Message): void;
    function doesNotThrow(block: () => unknown, message?: Message): void;
    function doesNotThrow(block: () => unknown, error: Validation, message?: Message): void;
    function rejects(block: (() => Promise<unknown>) | Promise<unknown>, message?: Message): Promise<void>;
    function rejects(
        block: (() => Promise<unknown>) | Promise<unknown>,
        error: Validation,
        message?: Message,
    ): Promise<void>;
    function doesNotReject(block: (() => Promise<unknown>) | Promise<unknown>, message?: Message): Promise<void>;
    function doesNotReject(
        block: (() => Promise<unknown>) | Promise<unknown>,
        error: Validation,
        message?: Message,
    ): Promise<void>;
    function match(value: string, regExp: RegExp, message?: Message): void;
    function doesNotMatch(value: string, regExp: RegExp, message?: Message): void;
    function fail(message?: Message): never;
    function ifError(value: unknown): asserts value is null | undefined;
    const strict: typeof mppAssert;
}

declare module "assert" {
    export = mppAssert;
}

declare module "node:assert" {
    export = mppAssert;
}

declare module "assert/strict" {
    export = mppAssert;
}

declare module "node:assert/strict" {
    export = mppAssert;
}

declare function mppTest(name?: string, fn?: mppTest.TestFn): Promise<void>;
declare function mppTest(name: string, options: mppTest.TestOptions, fn?: mppTest.TestFn): Promise<void>;
declare function mppTest(options: mppTest.TestOptions, fn?: mppTest.TestFn): Promise<void>;
declare function mppTest(fn: mppTest.TestFn): Promise<void>;

declare namespace mppTest {
    interface TestOptions {
        skip?: boolean | string;
        todo?: boolean | string;
        only?: boolean;
        timeout?: number;
    }
    interface HookOptions {
        timeout?: number;
    }
    type Done = (result?: unknown) => void;
    type TestFn = (t: TestContext, done: Done) => unknown;
    type SuiteFn = (s: SuiteContext) => unknown;
    type HookFn = (context: TestContext | SuiteContext, done: Done) => unknown;
    interface TestRegistrar {
        (name?: string, fn?: TestFn): Promise<void>;
        (name: string, options: TestOptions, fn?: TestFn): Promise<void>;
        (options: TestOptions, fn?: TestFn): Promise<void>;
        (fn: TestFn): Promise<void>;
    }
    interface TestFunction extends TestRegistrar {
        skip: TestRegistrar;
        todo: TestRegistrar;
        only: TestRegistrar;
    }
    interface SuiteRegistrar {
        (name?: string, fn?: SuiteFn): Promise<void>;
        (name: string, options: TestOptions, fn?: SuiteFn): Promise<void>;
        (options: TestOptions, fn?: SuiteFn): Promise<void>;
        (fn: SuiteFn): Promise<void>;
    }
    interface SuiteFunction extends SuiteRegistrar {
        skip: SuiteRegistrar;
        todo: SuiteRegistrar;
        only: SuiteRegistrar;
    }
    interface SuiteContext {
        readonly name: string;
        readonly fullName: string;
        readonly filePath: string;
        readonly signal: AbortSignal;
    }
    interface TestContext {
        readonly name: string;
        readonly fullName: string;
        readonly filePath: string;
        readonly signal: AbortSignal;
        readonly mock: MockTracker;
        readonly assert: typeof mppAssert;
        readonly test: TestRegistrar;
        skip(message?: string): void;
        todo(message?: string): void;
        diagnostic(message: string): void;
        before(fn?: HookFn, options?: HookOptions): void;
        after(fn?: HookFn, options?: HookOptions): void;
        beforeEach(fn?: HookFn, options?: HookOptions): void;
        afterEach(fn?: HookFn, options?: HookOptions): void;
    }
    type AnyFunction = (...args: any[]) => any;
    interface MockFunctionCall<F extends AnyFunction> {
        arguments: Parameters<F>;
        error: unknown;
        result: ReturnType<F> | undefined;
        stack: Error;
        target: unknown;
        this: unknown;
    }
    interface MockFunctionContext<F extends AnyFunction> {
        readonly calls: MockFunctionCall<F>[];
        callCount(): number;
        mockImplementation(implementation: F): void;
        mockImplementationOnce(implementation: F, onCall?: number): void;
        resetCalls(): void;
        restore(): void;
    }
    type Mock<F extends AnyFunction> = F & { mock: MockFunctionContext<F> };
    interface MockFunctionOptions {
        times?: number;
    }
    interface MockMethodOptions extends MockFunctionOptions {
        getter?: boolean;
        setter?: boolean;
    }
    interface MockHandle {
        restore(): void;
    }
    interface PlainResponse {
        status?: number;
        statusText?: string;
        headers?: Record<string, string>;
        body?: unknown;
    }
    type FetchAnswer = Response | PlainResponse | undefined;
    type FetchHandler = (request: Request) => FetchAnswer | Promise<FetchAnswer>;
    interface NetTarget {
        readonly host: string;
        readonly port: number;
        readonly tls: boolean;
    }
    type NetHandler = (peer: import("net").Socket, target: NetTarget) => unknown;
    interface MockTracker {
        fn<F extends AnyFunction = (...args: any[]) => undefined>(original?: F, options?: MockFunctionOptions): Mock<F>;
        fn<F extends AnyFunction, I extends AnyFunction = F>(
            original: F,
            implementation: I,
            options?: MockFunctionOptions,
        ): Mock<F | I>;
        method<O extends object, K extends keyof O>(
            object: O,
            methodName: K,
            implementation?: AnyFunction,
            options?: MockMethodOptions,
        ): O[K] extends AnyFunction ? Mock<O[K]> : Mock<AnyFunction>;
        getter<O extends object, K extends keyof O>(
            object: O,
            methodName: K,
            implementation?: () => O[K],
            options?: MockFunctionOptions,
        ): Mock<() => O[K]>;
        setter<O extends object, K extends keyof O>(
            object: O,
            methodName: K,
            implementation?: (value: O[K]) => void,
            options?: MockFunctionOptions,
        ): Mock<(value: O[K]) => void>;
        reset(): void;
        restoreAll(): void;
        fetch(handler: FetchHandler): MockHandle;
        net(handler: NetHandler): MockHandle;
        resource(name: string, value: unknown): MockHandle;
    }
    const skip: TestRegistrar;
    const todo: TestRegistrar;
    const only: TestRegistrar;
    const test: TestFunction;
    const it: TestFunction;
    const describe: SuiteFunction;
    const suite: SuiteFunction;
    function before(fn?: HookFn, options?: HookOptions): void;
    function after(fn?: HookFn, options?: HookOptions): void;
    function beforeEach(fn?: HookFn, options?: HookOptions): void;
    function afterEach(fn?: HookFn, options?: HookOptions): void;
    const mock: MockTracker;
}

declare module "test" {
    export = mppTest;
}

declare module "node:test" {
    export = mppTest;
}
