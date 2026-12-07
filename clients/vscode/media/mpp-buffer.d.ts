/// <reference lib="esnext" />

type BufferEncoding =
    | "utf8"
    | "utf-8"
    | "base64"
    | "base64url"
    | "hex"
    | "latin1"
    | "binary"
    | "ascii"
    | "utf16le"
    | "utf-16le"
    | "ucs2"
    | "ucs-2";

interface Buffer extends Uint8Array<ArrayBuffer> {
    toString(encoding?: BufferEncoding, start?: number, end?: number): string;
    toJSON(): { type: "Buffer"; data: number[] };
    equals(other: Uint8Array): boolean;
    compare(
        target: Uint8Array,
        targetStart?: number,
        targetEnd?: number,
        sourceStart?: number,
        sourceEnd?: number,
    ): -1 | 0 | 1;
    slice(start?: number, end?: number): Buffer;
    subarray(start?: number, end?: number): Buffer;
    copy(target: Uint8Array, targetStart?: number, sourceStart?: number, sourceEnd?: number): number;
    fill(value: string | number | Uint8Array, offset?: number, end?: number, encoding?: BufferEncoding): this;
    write(string: string, encoding?: BufferEncoding): number;
    write(string: string, offset: number, encoding?: BufferEncoding): number;
    write(string: string, offset: number, length: number, encoding?: BufferEncoding): number;
    indexOf(value: string | number | Uint8Array, byteOffset?: number, encoding?: BufferEncoding): number;
    lastIndexOf(value: string | number | Uint8Array, byteOffset?: number, encoding?: BufferEncoding): number;
    includes(value: string | number | Uint8Array, byteOffset?: number, encoding?: BufferEncoding): boolean;
    readUInt8(offset?: number): number;
    readUint8(offset?: number): number;
    readInt8(offset?: number): number;
    readUInt16LE(offset?: number): number;
    readUint16LE(offset?: number): number;
    readUInt16BE(offset?: number): number;
    readUint16BE(offset?: number): number;
    readInt16LE(offset?: number): number;
    readInt16BE(offset?: number): number;
    readUInt32LE(offset?: number): number;
    readUint32LE(offset?: number): number;
    readUInt32BE(offset?: number): number;
    readUint32BE(offset?: number): number;
    readInt32LE(offset?: number): number;
    readInt32BE(offset?: number): number;
    readFloatLE(offset?: number): number;
    readFloatBE(offset?: number): number;
    readDoubleLE(offset?: number): number;
    readDoubleBE(offset?: number): number;
    readBigInt64LE(offset?: number): bigint;
    readBigInt64BE(offset?: number): bigint;
    readBigUInt64LE(offset?: number): bigint;
    readBigUint64LE(offset?: number): bigint;
    readBigUInt64BE(offset?: number): bigint;
    readBigUint64BE(offset?: number): bigint;
    readUIntLE(offset: number, byteLength: number): number;
    readUintLE(offset: number, byteLength: number): number;
    readUIntBE(offset: number, byteLength: number): number;
    readUintBE(offset: number, byteLength: number): number;
    readIntLE(offset: number, byteLength: number): number;
    readIntBE(offset: number, byteLength: number): number;
    writeUInt8(value: number, offset?: number): number;
    writeUint8(value: number, offset?: number): number;
    writeInt8(value: number, offset?: number): number;
    writeUInt16LE(value: number, offset?: number): number;
    writeUint16LE(value: number, offset?: number): number;
    writeUInt16BE(value: number, offset?: number): number;
    writeUint16BE(value: number, offset?: number): number;
    writeInt16LE(value: number, offset?: number): number;
    writeInt16BE(value: number, offset?: number): number;
    writeUInt32LE(value: number, offset?: number): number;
    writeUint32LE(value: number, offset?: number): number;
    writeUInt32BE(value: number, offset?: number): number;
    writeUint32BE(value: number, offset?: number): number;
    writeInt32LE(value: number, offset?: number): number;
    writeInt32BE(value: number, offset?: number): number;
    writeFloatLE(value: number, offset?: number): number;
    writeFloatBE(value: number, offset?: number): number;
    writeDoubleLE(value: number, offset?: number): number;
    writeDoubleBE(value: number, offset?: number): number;
    writeBigInt64LE(value: bigint, offset?: number): number;
    writeBigInt64BE(value: bigint, offset?: number): number;
    writeBigUInt64LE(value: bigint, offset?: number): number;
    writeBigUint64LE(value: bigint, offset?: number): number;
    writeBigUInt64BE(value: bigint, offset?: number): number;
    writeBigUint64BE(value: bigint, offset?: number): number;
    writeUIntLE(value: number, offset: number, byteLength: number): number;
    writeUintLE(value: number, offset: number, byteLength: number): number;
    writeUIntBE(value: number, offset: number, byteLength: number): number;
    writeUintBE(value: number, offset: number, byteLength: number): number;
    writeIntLE(value: number, offset: number, byteLength: number): number;
    writeIntBE(value: number, offset: number, byteLength: number): number;
}

interface BufferConstructor {
    new (value: string | ArrayLike<number> | ArrayBuffer | number, encoding?: BufferEncoding): Buffer;
    readonly prototype: Buffer;
    readonly poolSize: number;
    from(string: string, encoding?: BufferEncoding): Buffer;
    from(arrayBuffer: ArrayBuffer, byteOffset?: number, length?: number): Buffer;
    from(data: ArrayLike<number> | Iterable<number> | Uint8Array | { type: "Buffer"; data: number[] }): Buffer;
    of(...items: number[]): Buffer;
    alloc(size: number, fill?: string | number | Uint8Array, encoding?: BufferEncoding): Buffer;
    allocUnsafe(size: number): Buffer;
    allocUnsafeSlow(size: number): Buffer;
    concat(list: readonly Uint8Array[], totalLength?: number): Buffer;
    byteLength(value: string | ArrayBuffer | ArrayBufferView, encoding?: BufferEncoding): number;
    isBuffer(value: unknown): value is Buffer;
    isEncoding(encoding: string): encoding is BufferEncoding;
    compare(a: Uint8Array, b: Uint8Array): -1 | 0 | 1;
}

declare const Buffer: BufferConstructor;

declare namespace mppBuffer {
    type Encoding = BufferEncoding;
    const Buffer: BufferConstructor;
    type Buffer = globalThis.Buffer;
    const kMaxLength: number;
    const kStringMaxLength: number;
    const constants: { readonly MAX_LENGTH: number; readonly MAX_STRING_LENGTH: number };
    const Blob: typeof globalThis.Blob;
}

declare module "buffer" {
    export = mppBuffer;
}

declare module "node:buffer" {
    export = mppBuffer;
}

declare namespace mppPath {
    interface ParsedPath {
        root: string;
        dir: string;
        base: string;
        ext: string;
        name: string;
    }
    interface FormatInputPathObject {
        root?: string;
        dir?: string;
        base?: string;
        ext?: string;
        name?: string;
    }
    const sep: "/";
    const delimiter: ":";
    const posix: typeof mppPath;
    function join(...paths: string[]): string;
    function resolve(...paths: string[]): string;
    function normalize(path: string): string;
    function basename(path: string, suffix?: string): string;
    function dirname(path: string): string;
    function extname(path: string): string;
    function parse(path: string): ParsedPath;
    function format(pathObject: FormatInputPathObject): string;
    function isAbsolute(path: string): boolean;
    function relative(from: string, to: string): string;
    function toNamespacedPath(path: string): string;
}

declare module "path" {
    export = mppPath;
}

declare module "node:path" {
    export = mppPath;
}

declare module "path/posix" {
    export = mppPath;
}

declare module "node:path/posix" {
    export = mppPath;
}
