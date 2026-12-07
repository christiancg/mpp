const kDestroyed = Symbol("kDestroyed");
const kIsReadable = Symbol("kIsReadable");
const kIsWritable = Symbol("kIsWritable");
let defaultHighWaterMark = 65536;
const defaultObjectHighWaterMark = 16;

function streamError(Kind, code, message) {
    const error = new Kind(message);
    error.code = code;
    return error;
}

function describeReceived(value) {
    if (value === null) {
        return "null";
    }
    if (value === undefined) {
        return "undefined";
    }
    if (typeof value === "function") {
        return `function ${value.name}`;
    }
    if (typeof value === "object") {
        return value.constructor?.name ? `an instance of ${value.constructor.name}` : "an instance of Object";
    }
    const shown = String(value).length > 25 ? `${String(value).slice(0, 25)}...` : String(value);
    return `type ${typeof value} (${typeof value === "string" ? `'${shown}'` : shown})`;
}

function invalidArgType(name, expected, value) {
    return streamError(TypeError, "ERR_INVALID_ARG_TYPE",
        `The "${name}" argument must be ${expected}. Received ${describeReceived(value)}`);
}

function abortError(reason) {
    const error = new Error("The operation was aborted");
    error.name = "AbortError";
    error.code = "ABORT_ERR";
    if (reason !== undefined) {
        error.cause = reason;
    }
    return error;
}

function nextTick(fn, ...args) {
    queueMicrotask(() => fn(...args));
}

function getHighWaterMark(options, key, objectMode) {
    const mark = options?.highWaterMark ?? options?.[key];
    if (mark === undefined || mark === null) {
        return objectMode ? defaultObjectHighWaterMark : defaultHighWaterMark;
    }
    if (!Number.isInteger(mark) || mark < 0) {
        const name = options?.highWaterMark !== undefined ? "options.highWaterMark" : `options.${key}`;
        throw streamError(TypeError, "ERR_INVALID_ARG_VALUE",
            `The property '${name}' is invalid. Received ${mark}`);
    }
    return mark;
}

function isUint8Array(value) {
    return value instanceof Uint8Array;
}

function toBuffer(chunk, encoding) {
    if (typeof chunk === "string") {
        return Buffer.from(chunk, encoding || "utf8");
    }
    if (Buffer.isBuffer(chunk)) {
        return chunk;
    }
    return Buffer.from(chunk.buffer, chunk.byteOffset, chunk.byteLength);
}

class StreamDecoder {
    #encoding;
    #utf8;
    #pending = Buffer.alloc(0);

    constructor(encoding) {
        const normalized = encoding === undefined || encoding === null || encoding === "" ? "utf8"
            : String(encoding).toLowerCase();
        this.#encoding = normalized === "utf-8" ? "utf8" : normalized === "ucs2" || normalized === "ucs-2"
            || normalized === "utf-16le" ? "utf16le" : normalized === "binary" ? "latin1" : normalized;
        if (!Buffer.isEncoding(this.#encoding)) {
            throw streamError(TypeError, "ERR_UNKNOWN_ENCODING", `Unknown encoding: ${encoding}`);
        }
        this.#utf8 = this.#encoding === "utf8" ? new TextDecoder() : null;
    }

    get encoding() {
        return this.#encoding;
    }

    write(buffer) {
        if (this.#utf8 !== null) {
            return this.#utf8.decode(buffer, { stream: true });
        }
        const unit = this.#encoding === "utf16le" ? 2 : this.#encoding.startsWith("base64") ? 3 : 1;
        if (unit === 1) {
            return Buffer.from(buffer.buffer, buffer.byteOffset, buffer.byteLength).toString(this.#encoding);
        }
        const all = Buffer.concat([this.#pending, buffer]);
        const whole = all.length - (all.length % unit);
        this.#pending = Buffer.from(all.subarray(whole));
        return all.subarray(0, whole).toString(this.#encoding);
    }

    end() {
        if (this.#utf8 !== null) {
            return this.#utf8.decode();
        }
        const rest = this.#pending;
        this.#pending = Buffer.alloc(0);
        return rest.length > 0 ? rest.toString(this.#encoding) : "";
    }
}

class Stream extends EventEmitter {
    constructor(options) {
        super(options);
    }

    pipe(destination, options) {
        const source = this;
        const ondata = (chunk) => {
            if (destination.writable && destination.write(chunk) === false && source.pause) {
                source.pause();
            }
        };
        source.on("data", ondata);
        const ondrain = () => {
            if (source.readable && source.resume) {
                source.resume();
            }
        };
        destination.on("drain", ondrain);
        if (options?.end !== false) {
            source.on("end", () => destination.end());
        }
        destination.emit("pipe", source);
        return destination;
    }
}
