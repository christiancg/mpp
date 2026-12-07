/// <reference lib="dom" />
/// <reference lib="esnext" />

declare class mppStream extends mppStreamBase {}

declare class mppStreamBase {
    pipe<T extends mppStream.NodeJS.WritableStream>(destination: T, options?: { end?: boolean }): T;
    on(event: string | symbol, listener: mppStream.Listener): this;
    once(event: string | symbol, listener: mppStream.Listener): this;
    off(event: string | symbol, listener: mppStream.Listener): this;
    addListener(event: string | symbol, listener: mppStream.Listener): this;
    prependListener(event: string | symbol, listener: mppStream.Listener): this;
    prependOnceListener(event: string | symbol, listener: mppStream.Listener): this;
    removeListener(event: string | symbol, listener: mppStream.Listener): this;
    removeAllListeners(event?: string | symbol): this;
    emit(event: string | symbol, ...args: any[]): boolean;
    listeners(event: string | symbol): mppStream.Listener[];
    rawListeners(event: string | symbol): mppStream.Listener[];
    listenerCount(event: string | symbol): number;
    eventNames(): (string | symbol)[];
    setMaxListeners(n: number): this;
    getMaxListeners(): number;
}

declare namespace mppStream {
    type Callback = (error?: Error | null) => void;
    type BufferEncodingName = BufferEncoding | "buffer";
    interface StreamOptions {
        highWaterMark?: number;
        objectMode?: boolean;
        emitClose?: boolean;
        autoDestroy?: boolean;
        signal?: AbortSignal;
        destroy?: (this: any, error: Error | null, callback: Callback) => void;
    }
    interface ReadableOptions extends StreamOptions {
        encoding?: BufferEncoding;
        read?: (this: Readable, size: number) => void;
    }
    interface WritableOptions extends StreamOptions {
        decodeStrings?: boolean;
        defaultEncoding?: BufferEncoding;
        write?: (this: Writable, chunk: any, encoding: BufferEncodingName, callback: Callback) => void;
        writev?: (this: Writable, chunks: { chunk: any; encoding: BufferEncodingName }[], callback: Callback) => void;
        final?: (this: Writable, callback: Callback) => void;
    }
    interface DuplexOptions extends ReadableOptions, WritableOptions {
        allowHalfOpen?: boolean;
        readable?: boolean;
        writable?: boolean;
        readableObjectMode?: boolean;
        writableObjectMode?: boolean;
        readableHighWaterMark?: number;
        writableHighWaterMark?: number;
    }
    interface TransformOptions extends DuplexOptions {
        transform?: (
            this: Transform,
            chunk: any,
            encoding: BufferEncodingName,
            callback: (error?: Error | null, data?: any) => void,
        ) => void;
        flush?: (this: Transform, callback: (error?: Error | null, data?: any) => void) => void;
    }
    interface FinishedOptions {
        readable?: boolean;
        writable?: boolean;
        error?: boolean;
        signal?: AbortSignal;
    }

    type Listener = (...args: any[]) => void;

    class Stream extends mppStreamBase {}

    namespace NodeJS {
        interface WritableStream {
            write(chunk: any, callback?: Callback): boolean;
            end(callback?: () => void): this;
        }
    }

    class Readable extends Stream implements AsyncIterable<any> {
        constructor(options?: ReadableOptions);
        static from(
            iterable: Iterable<any> | AsyncIterable<any> | string | Buffer,
            options?: ReadableOptions,
        ): Readable;
        static fromWeb(
            stream: ReadableStream,
            options?: { encoding?: BufferEncoding; highWaterMark?: number; objectMode?: boolean; signal?: AbortSignal },
        ): Readable;
        static toWeb(readable: Readable): ReadableStream;
        static isDisturbed(stream: Readable | ReadableStream): boolean;
        readonly readable: boolean;
        readonly readableAborted: boolean;
        readonly readableBuffer: any[];
        readonly readableDidRead: boolean;
        readonly readableEncoding: BufferEncoding | null;
        readonly readableEnded: boolean;
        readableFlowing: boolean | null;
        readonly readableHighWaterMark: number;
        readonly readableLength: number;
        readonly readableObjectMode: boolean;
        readonly errored: Error | null;
        readonly closed: boolean;
        destroyed: boolean;
        _read(size: number): void;
        _destroy(error: Error | null, callback: Callback): void;
        read(size?: number): any;
        push(chunk: any, encoding?: BufferEncoding): boolean;
        unshift(chunk: any, encoding?: BufferEncoding): boolean;
        setEncoding(encoding: BufferEncoding): this;
        pause(): this;
        resume(): this;
        isPaused(): boolean;
        unpipe(destination?: NodeJS.WritableStream): this;
        destroy(error?: Error, callback?: Callback): this;
        iterator(options?: { destroyOnReturn?: boolean }): AsyncIterableIterator<any>;
        [Symbol.asyncIterator](): AsyncIterableIterator<any>;
        map(fn: (chunk: any) => any): Readable;
        filter(fn: (chunk: any) => boolean | Promise<boolean>): Readable;
        take(limit: number): Readable;
        drop(limit: number): Readable;
        forEach(fn: (chunk: any) => void | Promise<void>): Promise<void>;
        toArray(): Promise<any[]>;
        some(fn: (chunk: any) => boolean | Promise<boolean>): Promise<boolean>;
        every(fn: (chunk: any) => boolean | Promise<boolean>): Promise<boolean>;
        find(fn: (chunk: any) => boolean | Promise<boolean>): Promise<any>;
        reduce<T = any>(fn: (accumulator: T, chunk: any) => T | Promise<T>, initial?: T): Promise<T>;
    }

    class Writable extends Stream implements NodeJS.WritableStream {
        constructor(options?: WritableOptions);
        static fromWeb(
            stream: WritableStream,
            options?: { decodeStrings?: boolean; highWaterMark?: number; objectMode?: boolean },
        ): Writable;
        static toWeb(writable: Writable): WritableStream;
        readonly writable: boolean;
        readonly writableAborted: boolean;
        readonly writableBuffer: any[];
        readonly writableEnded: boolean;
        readonly writableFinished: boolean;
        readonly writableHighWaterMark: number;
        readonly writableLength: number;
        readonly writableObjectMode: boolean;
        readonly writableCorked: number;
        readonly writableNeedDrain: boolean;
        readonly errored: Error | null;
        readonly closed: boolean;
        destroyed: boolean;
        _write(chunk: any, encoding: BufferEncodingName, callback: Callback): void;
        _writev?(chunks: { chunk: any; encoding: BufferEncodingName }[], callback: Callback): void;
        _final?(callback: Callback): void;
        _destroy(error: Error | null, callback: Callback): void;
        write(chunk: any, callback?: Callback): boolean;
        write(chunk: any, encoding: BufferEncoding, callback?: Callback): boolean;
        end(callback?: () => void): this;
        end(chunk: any, callback?: () => void): this;
        end(chunk: any, encoding: BufferEncoding, callback?: () => void): this;
        cork(): void;
        uncork(): void;
        setDefaultEncoding(encoding: BufferEncoding): this;
        destroy(error?: Error, callback?: Callback): this;
    }

    class Duplex extends Readable implements NodeJS.WritableStream {
        constructor(options?: DuplexOptions);
        allowHalfOpen: boolean;
        readonly writable: boolean;
        readonly writableAborted: boolean;
        readonly writableBuffer: any[];
        readonly writableEnded: boolean;
        readonly writableFinished: boolean;
        readonly writableHighWaterMark: number;
        readonly writableLength: number;
        readonly writableObjectMode: boolean;
        readonly writableCorked: number;
        readonly writableNeedDrain: boolean;
        _write(chunk: any, encoding: BufferEncodingName, callback: Callback): void;
        _final?(callback: Callback): void;
        write(chunk: any, callback?: Callback): boolean;
        write(chunk: any, encoding: BufferEncoding, callback?: Callback): boolean;
        end(callback?: () => void): this;
        end(chunk: any, callback?: () => void): this;
        end(chunk: any, encoding: BufferEncoding, callback?: () => void): this;
        cork(): void;
        uncork(): void;
        setDefaultEncoding(encoding: BufferEncoding): this;
    }

    class Transform extends Duplex {
        constructor(options?: TransformOptions);
        _transform(
            chunk: any,
            encoding: BufferEncodingName,
            callback: (error?: Error | null, data?: any) => void,
        ): void;
        _flush?(callback: (error?: Error | null, data?: any) => void): void;
    }

    class PassThrough extends Transform {}

    type PipelineStage =
        | NodeJS.WritableStream
        | Readable
        | Iterable<any>
        | AsyncIterable<any>
        | ((source: AsyncIterable<any>, options: { signal?: AbortSignal }) => AsyncIterable<any> | Promise<any>);

    function pipeline(...streams: [...PipelineStage[], (error: Error | null | undefined, value?: any) => void]): any;
    function finished(stream: Readable | Writable, callback: (error?: Error | null) => void): () => void;
    function finished(
        stream: Readable | Writable,
        options: FinishedOptions,
        callback: (error?: Error | null) => void,
    ): () => void;
    function addAbortSignal<T extends Readable | Writable>(signal: AbortSignal, stream: T): T;
    function isReadable(stream: unknown): boolean;
    function isWritable(stream: unknown): boolean;
    function isErrored(stream: unknown): boolean;
    function isDisturbed(stream: unknown): boolean;
    function getDefaultHighWaterMark(objectMode: boolean): number;
    function setDefaultHighWaterMark(objectMode: boolean, value: number): void;

    namespace promises {
        function pipeline(...streams: [...PipelineStage[], { signal?: AbortSignal; end?: boolean }?]): Promise<any>;
        function pipeline(...streams: PipelineStage[]): Promise<any>;
        function finished(stream: Readable | Writable, options?: FinishedOptions): Promise<void>;
    }
}

declare namespace mppStreamWeb {
    const ReadableStream: typeof globalThis.ReadableStream & {
        from<R = any>(iterable: Iterable<R | PromiseLike<R>> | AsyncIterable<R>): globalThis.ReadableStream<R>;
    };
    const ReadableStreamDefaultReader: typeof globalThis.ReadableStreamDefaultReader;
    const ReadableStreamBYOBReader: typeof globalThis.ReadableStreamBYOBReader;
    const ReadableStreamDefaultController: typeof globalThis.ReadableStreamDefaultController;
    const ReadableByteStreamController: typeof globalThis.ReadableByteStreamController;
    const ReadableStreamBYOBRequest: typeof globalThis.ReadableStreamBYOBRequest;
    const WritableStream: typeof globalThis.WritableStream;
    const WritableStreamDefaultWriter: typeof globalThis.WritableStreamDefaultWriter;
    const WritableStreamDefaultController: typeof globalThis.WritableStreamDefaultController;
    const TransformStream: typeof globalThis.TransformStream;
    const TransformStreamDefaultController: typeof globalThis.TransformStreamDefaultController;
    const ByteLengthQueuingStrategy: typeof globalThis.ByteLengthQueuingStrategy;
    const CountQueuingStrategy: typeof globalThis.CountQueuingStrategy;
    const TextEncoderStream: typeof globalThis.TextEncoderStream;
    const TextDecoderStream: typeof globalThis.TextDecoderStream;
    const CompressionStream: typeof globalThis.CompressionStream;
    const DecompressionStream: typeof globalThis.DecompressionStream;
}

declare module "stream" {
    export = mppStream;
}

declare module "node:stream" {
    export = mppStream;
}

declare module "stream/promises" {
    export = mppStream.promises;
}

declare module "node:stream/promises" {
    export = mppStream.promises;
}

declare module "stream/web" {
    export = mppStreamWeb;
}

declare module "node:stream/web" {
    export = mppStreamWeb;
}
