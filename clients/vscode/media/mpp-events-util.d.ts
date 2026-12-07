/// <reference lib="dom" />

declare namespace mppEvents {
    type Listener = (...args: any[]) => void;
    type AnyFunction = (...args: any[]) => unknown;
    interface EventEmitterOptions {
        captureRejections?: boolean;
    }
    interface AbortableOptions {
        signal?: AbortSignal;
    }
    class EventEmitter {
        constructor(options?: EventEmitterOptions);
        setMaxListeners(n: number): this;
        getMaxListeners(): number;
        emit(name: string | symbol, ...args: any[]): boolean;
        on(name: string | symbol, listener: Listener): this;
        addListener(name: string | symbol, listener: Listener): this;
        prependListener(name: string | symbol, listener: Listener): this;
        once(name: string | symbol, listener: Listener): this;
        prependOnceListener(name: string | symbol, listener: Listener): this;
        off(name: string | symbol, listener: Listener): this;
        removeListener(name: string | symbol, listener: Listener): this;
        removeAllListeners(name?: string | symbol): this;
        listeners(name: string | symbol): AnyFunction[];
        rawListeners(name: string | symbol): AnyFunction[];
        listenerCount(name: string | symbol, listener?: Listener): number;
        eventNames(): (string | symbol)[];
    }
    namespace EventEmitter {
        const EventEmitter: typeof mppEvents.EventEmitter;
        const errorMonitor: unique symbol;
        const captureRejectionSymbol: unique symbol;
        let captureRejections: boolean;
        let defaultMaxListeners: number;
        function once(
            emitter: EventEmitter | EventTarget,
            name: string | symbol,
            options?: AbortableOptions,
        ): Promise<any[]>;
        function on(
            emitter: EventEmitter | EventTarget,
            name: string | symbol,
            options?: AbortableOptions,
        ): AsyncIterableIterator<any[]>;
        function listenerCount(emitter: EventEmitter, name: string | symbol): number;
        function getEventListeners(emitter: EventEmitter | EventTarget, name: string | symbol): AnyFunction[];
        function setMaxListeners(n?: number, ...targets: (EventEmitter | EventTarget)[]): void;
    }
}

declare module "events" {
    import EventEmitter = mppEvents.EventEmitter;
    export = EventEmitter;
}

declare module "node:events" {
    import EventEmitter = mppEvents.EventEmitter;
    export = EventEmitter;
}

declare namespace mppUtil {
    interface InspectOptions {
        showHidden?: boolean;
        depth?: number | null;
        colors?: boolean;
        customInspect?: boolean;
        showProxy?: boolean;
        maxArrayLength?: number | null;
        maxStringLength?: number | null;
        breakLength?: number;
        compact?: boolean | number;
        sorted?: boolean | ((a: string, b: string) => number);
        getters?: boolean | "get" | "set";
        numericSeparator?: boolean;
    }
    interface Inspect {
        (value: unknown, options?: InspectOptions): string;
        (value: unknown, showHidden?: boolean, depth?: number | null, colors?: boolean): string;
        readonly custom: unique symbol;
        defaultOptions: InspectOptions;
    }
    interface Promisify {
        <T>(fn: (callback: (error: any, value: T) => void) => void): () => Promise<T>;
        <A, T>(fn: (a: A, callback: (error: any, value: T) => void) => void): (a: A) => Promise<T>;
        <A, B, T>(fn: (a: A, b: B, callback: (error: any, value: T) => void) => void): (a: A, b: B) => Promise<T>;
        <A, B, C, T>(
            fn: (a: A, b: B, c: C, callback: (error: any, value: T) => void) => void,
        ): (a: A, b: B, c: C) => Promise<T>;
        (fn: (...args: any[]) => void): (...args: any[]) => Promise<any>;
        readonly custom: unique symbol;
    }
    interface DebugLogger {
        (message: string, ...args: unknown[]): void;
        enabled: boolean;
    }
    const inspect: Inspect;
    const promisify: Promisify;
    function format(format?: unknown, ...args: unknown[]): string;
    function formatWithOptions(options: InspectOptions, format?: unknown, ...args: unknown[]): string;
    function callbackify<T>(fn: (...args: any[]) => Promise<T>): (...args: any[]) => void;
    function deprecate<T extends (...args: any[]) => unknown>(fn: T, message: string, code?: string): T;
    function inherits(
        constructor: abstract new (...args: any[]) => unknown,
        superConstructor: abstract new (...args: any[]) => unknown,
    ): void;
    function isDeepStrictEqual(a: unknown, b: unknown): boolean;
    function debuglog(section: string): DebugLogger;
    function debug(section: string): DebugLogger;
    function stripVTControlCharacters(text: string): string;
    function styleText(format: string | string[], text: string): string;
    function toUSVString(text: string): string;
    function isArray(value: unknown): value is unknown[];
    function isError(value: unknown): value is Error;
    function isFunction(value: unknown): value is (...args: any[]) => unknown;
    function isString(value: unknown): value is string;
    function isNumber(value: unknown): value is number;
    function isBoolean(value: unknown): value is boolean;
    function isUndefined(value: unknown): value is undefined;
    function isNull(value: unknown): value is null;
    function isNullOrUndefined(value: unknown): value is null | undefined;
    function isObject(value: unknown): value is object;
    function isPrimitive(value: unknown): boolean;
    function isSymbol(value: unknown): value is symbol;
    function isRegExp(value: unknown): value is RegExp;
    function isDate(value: unknown): value is Date;
    const TextEncoder: typeof globalThis.TextEncoder;
    const TextDecoder: typeof globalThis.TextDecoder;
    namespace types {
        function isPromise(value: unknown): value is Promise<unknown>;
        function isRegExp(value: unknown): value is RegExp;
        function isDate(value: unknown): value is Date;
        function isMap(value: unknown): value is Map<unknown, unknown>;
        function isSet(value: unknown): value is Set<unknown>;
        function isWeakMap(value: unknown): value is WeakMap<object, unknown>;
        function isWeakSet(value: unknown): value is WeakSet<object>;
        function isNativeError(value: unknown): value is Error;
        function isTypedArray(value: unknown): value is ArrayBufferView;
        function isArrayBuffer(value: unknown): value is ArrayBuffer;
        function isAnyArrayBuffer(value: unknown): value is ArrayBuffer;
        function isSharedArrayBuffer(value: unknown): false;
        function isArrayBufferView(value: unknown): value is ArrayBufferView;
        function isDataView(value: unknown): value is DataView;
        function isAsyncFunction(value: unknown): boolean;
        function isGeneratorFunction(value: unknown): boolean;
        function isGeneratorObject(value: unknown): value is Generator;
        function isBoxedPrimitive(value: unknown): boolean;
        function isNumberObject(value: unknown): value is object;
        function isStringObject(value: unknown): value is object;
        function isBooleanObject(value: unknown): value is object;
        function isBigIntObject(value: unknown): value is object;
        function isSymbolObject(value: unknown): value is object;
        function isProxy(value: unknown): boolean;
        function isModuleNamespaceObject(value: unknown): boolean;
        function isArgumentsObject(value: unknown): value is IArguments;
        function isExternal(value: unknown): false;
        function isCryptoKey(value: unknown): value is CryptoKey;
        function isKeyObject(value: unknown): boolean;
        function isUint8Array(value: unknown): value is Uint8Array;
        function isUint8ClampedArray(value: unknown): value is Uint8ClampedArray;
        function isUint16Array(value: unknown): value is Uint16Array;
        function isUint32Array(value: unknown): value is Uint32Array;
        function isInt8Array(value: unknown): value is Int8Array;
        function isInt16Array(value: unknown): value is Int16Array;
        function isInt32Array(value: unknown): value is Int32Array;
        function isFloat32Array(value: unknown): value is Float32Array;
        function isFloat64Array(value: unknown): value is Float64Array;
        function isBigInt64Array(value: unknown): value is BigInt64Array;
        function isBigUint64Array(value: unknown): value is BigUint64Array;
    }
}

declare module "util" {
    export = mppUtil;
}

declare module "node:util" {
    export = mppUtil;
}
