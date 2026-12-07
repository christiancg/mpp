let codecNatives;
let textDecoderStreamRecordOf;

const NativeTextEncoder = TextEncoder;
const NativeTextDecoder = TextDecoder;
const COMPRESSION_FORMATS = ["deflate", "deflate-raw", "gzip"];
const REPLACEMENT_CHARACTER_BYTES = [0xef, 0xbf, 0xbd];

function createInternalTransform(transform, flush, cancel) {
    const stream = {};
    const startPromise = resolvedWith(undefined);
    initializeTransformStream(stream, startPromise, 1, () => 1, 0, () => 1);
    const controller = { stream: undefined };
    const guarded = (algorithm) => (...args) => {
        try {
            algorithm(controller, ...args);
            return resolvedWith(undefined);
        } catch (error) {
            return rejectedWith(error);
        }
    };
    setUpTransformController(stream, controller, guarded(transform), guarded(flush),
        (reason) => {
            cancel(reason);
            return resolvedWith(undefined);
        });
    return stream;
}

function bufferSourceBytes(chunk, context) {
    if (chunk instanceof ArrayBuffer) {
        return new Uint8Array(chunk.slice(0));
    }
    if (ArrayBuffer.isView(chunk) && !(typeof SharedArrayBuffer === "function"
        && chunk.buffer instanceof SharedArrayBuffer)) {
        return cloneAsUint8Array(chunk);
    }
    throw typeError(`${context}: the chunk must be an ArrayBuffer or an ArrayBufferView`);
}

function enqueueIfNotEmpty(controller, bytes) {
    if (bytes.byteLength > 0) {
        transformControllerEnqueue(controller, new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength));
    }
}

const transformRecords = new Map();

function genericThis(value, brand) {
    const record = transformRecords.get(brand)?.(value);
    if (record === undefined) {
        throw typeError("Illegal invocation");
    }
    return record;
}

class TextEncoderStream {
    #record;

    static {
        transformRecords.set("TextEncoderStream", (value) => (isObject(value) && #record in value ? value.#record
            : undefined));
    }

    constructor() {
        const encoder = new NativeTextEncoder();
        let pending = null;
        const transform = (controller, chunk) => {
            if (typeof chunk === "symbol") {
                throw typeError("Cannot convert a Symbol value to a string");
            }
            let text = String(chunk);
            if (pending !== null) {
                text = pending + text;
                pending = null;
            }
            const last = text.charCodeAt(text.length - 1);
            if (last >= 0xd800 && last <= 0xdbff) {
                pending = text.slice(-1);
                text = text.slice(0, -1);
            }
            if (text.length > 0) {
                transformControllerEnqueue(controller, encoder.encode(text));
            }
        };
        const flush = (controller) => {
            if (pending !== null) {
                transformControllerEnqueue(controller, new Uint8Array(REPLACEMENT_CHARACTER_BYTES));
            }
        };
        this.#record = createInternalTransform(transform, flush, () => undefined);
    }

    get encoding() {
        genericThis(this, "TextEncoderStream");
        return "utf-8";
    }

    get readable() {
        return publicReadable(genericThis(this, "TextEncoderStream").readable);
    }

    get writable() {
        return publicWritable(genericThis(this, "TextEncoderStream").writable);
    }
}

class TextDecoderStream {
    #record;
    #decoder;

    constructor(label = "utf-8", options = undefined) {
        const decoder = new NativeTextDecoder(label, options);
        const transform = (controller, chunk) => {
            const text = decoder.decode(bufferSourceBytes(chunk, "TextDecoderStream"), { stream: true });
            if (text.length > 0) {
                transformControllerEnqueue(controller, text);
            }
        };
        const flush = (controller) => {
            const text = decoder.decode();
            if (text.length > 0) {
                transformControllerEnqueue(controller, text);
            }
        };
        this.#record = createInternalTransform(transform, flush, () => undefined);
        this.#decoder = decoder;
    }

    static {
        textDecoderStreamRecordOf = (value) => (isObject(value) && #decoder in value ? value.#decoder : undefined);
        transformRecords.set("TextDecoderStream", (value) => (isObject(value) && #record in value ? value.#record
            : undefined));
    }

    get encoding() {
        return decoderThis(this).encoding;
    }

    get fatal() {
        return decoderThis(this).fatal;
    }

    get ignoreBOM() {
        return decoderThis(this).ignoreBOM;
    }

    get readable() {
        return publicReadable(genericThis(this, "TextDecoderStream").readable);
    }

    get writable() {
        return publicWritable(genericThis(this, "TextDecoderStream").writable);
    }
}

function decoderThis(value) {
    const decoder = textDecoderStreamRecordOf(value);
    if (decoder === undefined) {
        throw typeError("Illegal invocation");
    }
    return decoder;
}

function compressionFormatOf(format, context) {
    const text = String(format);
    if (!COMPRESSION_FORMATS.includes(text)) {
        throw typeError(`${context}: Unsupported compression format: '${text}'`);
    }
    return text;
}

function codecTransform(handle, push, finish, context, check = () => undefined) {
    let ended = false;
    const end = () => {
        if (!ended) {
            ended = true;
            codecNatives.codecEnd(handle);
        }
    };
    const transform = (controller, chunk) => {
        try {
            enqueueIfNotEmpty(controller, push(handle, bufferSourceBytes(chunk, context)));
            check(handle);
        } catch (error) {
            end();
            throw error;
        }
    };
    const flush = (controller) => {
        ended = true;
        enqueueIfNotEmpty(controller, finish(handle));
    };
    return createInternalTransform(transform, flush, end);
}

class CompressionStream {
    #record;

    static {
        transformRecords.set("CompressionStream", (value) => (isObject(value) && #record in value ? value.#record
            : undefined));
    }

    constructor(format) {
        const name = compressionFormatOf(format, "CompressionStream");
        this.#record = codecTransform(codecNatives.compressStart(name), codecNatives.compressPush,
            codecNatives.compressFinish, "CompressionStream");
    }

    get readable() {
        return publicReadable(genericThis(this, "CompressionStream").readable);
    }

    get writable() {
        return publicWritable(genericThis(this, "CompressionStream").writable);
    }
}

class DecompressionStream {
    #record;

    static {
        transformRecords.set("DecompressionStream", (value) => (isObject(value) && #record in value ? value.#record
            : undefined));
    }

    constructor(format) {
        const name = compressionFormatOf(format, "DecompressionStream");
        this.#record = codecTransform(codecNatives.decompressStart(name), codecNatives.decompressPush,
            codecNatives.decompressFinish, "DecompressionStream", codecNatives.decompressCheck);
    }

    get readable() {
        return publicReadable(genericThis(this, "DecompressionStream").readable);
    }

    get writable() {
        return publicWritable(genericThis(this, "DecompressionStream").writable);
    }
}
