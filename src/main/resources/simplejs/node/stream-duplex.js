class Writable extends Stream {
    constructor(options) {
        super(options);
        this._writableState = new WritableState(options, this, false);
        installWritableOptions(this, options);
    }

    pipe() {
        errorOrDestroy(this, streamError(Error, "ERR_STREAM_CANNOT_PIPE", "Cannot pipe, not readable"));
    }

    static [Symbol.hasInstance](object) {
        if (this !== Writable) {
            return Function.prototype[Symbol.hasInstance].call(this, object);
        }
        return Boolean(object && object._writableState instanceof WritableState);
    }

    _write(chunk, encoding, callback) {
        if (this._writev) {
            this._writev([{ chunk, encoding }], callback);
        } else {
            throw streamError(Error, "ERR_METHOD_NOT_IMPLEMENTED", "The _write() method is not implemented");
        }
    }

    _destroy(error, callback) {
        callback(error);
    }

    destroy(error, callback) {
        const state = this._writableState;
        if (!state.destroyed && (state.bufferedIndex < state.buffered.length || state[kOnFinished].length)) {
            nextTick(errorBuffer, state);
        }
        return destroyStream.call(this, error, callback);
    }

    write(chunk, encoding, callback) {
        return writeChunk(this, chunk, encoding, callback) === true;
    }

    cork() {
        this._writableState.corked++;
    }

    uncork() {
        const state = this._writableState;
        if (state.corked) {
            state.corked--;
            if (!state.writing) {
                clearBuffer(this, state);
            }
        }
    }

    setDefaultEncoding(encoding) {
        const normalized = typeof encoding === "string" ? encoding.toLowerCase() : encoding;
        if (!Buffer.isEncoding(normalized)) {
            throw streamError(TypeError, "ERR_UNKNOWN_ENCODING", `Unknown encoding: ${encoding}`);
        }
        this._writableState.defaultEncoding = normalized;
        return this;
    }

    end(chunk, encoding, callback) {
        const state = this._writableState;
        if (typeof chunk === "function") {
            callback = chunk;
            chunk = null;
            encoding = null;
        } else if (typeof encoding === "function") {
            callback = encoding;
            encoding = null;
        }
        let error;
        if (chunk !== null && chunk !== undefined) {
            const result = writeChunk(this, chunk, encoding);
            if (result instanceof Error) {
                error = result;
            }
        }
        if (state.corked) {
            state.corked = 1;
            this.uncork();
        }
        if (!error) {
            if (!state.errored && !state.ending) {
                state.ending = true;
                finishMaybe(this, state, true);
                state.ended = true;
            } else if (state.finished) {
                error = streamError(Error, "ERR_STREAM_ALREADY_FINISHED", "Cannot call end after a stream was finished");
            } else if (state.destroyed) {
                error = destroyedError("end");
            }
        }
        if (typeof callback === "function") {
            if (error || state.finished) {
                nextTick(callback, error);
            } else {
                state[kOnFinished].push(callback);
            }
        }
        return this;
    }

    get writable() {
        const state = this._writableState;
        return Boolean(state) && state.writable !== false && !state.destroyed && !state.errored && !state.ending
            && !state.ended;
    }

    set writable(value) {
        if (this._writableState) {
            this._writableState.writable = Boolean(value);
        }
    }

    get writableFinished() {
        return this._writableState ? this._writableState.finished : false;
    }

    get writableObjectMode() {
        return this._writableState ? this._writableState.objectMode : false;
    }

    get writableBuffer() {
        const state = this._writableState;
        return state ? state.buffered.slice(state.bufferedIndex) : [];
    }

    get writableEnded() {
        return this._writableState ? this._writableState.ending : false;
    }

    get writableNeedDrain() {
        const state = this._writableState;
        return state ? !state.destroyed && !state.ending && state.needDrain : false;
    }

    get writableHighWaterMark() {
        return this._writableState?.highWaterMark;
    }

    get writableCorked() {
        return this._writableState ? this._writableState.corked : 0;
    }

    get writableLength() {
        return this._writableState?.length;
    }

    get writableAborted() {
        const state = this._writableState;
        return Boolean(state.writable !== false && (state.destroyed || state.errored) && !state.finished);
    }

    get errored() {
        return this._writableState?.errored ?? null;
    }

    get closed() {
        return this._writableState ? this._writableState.closed : false;
    }

    get destroyed() {
        return this._writableState ? this._writableState.destroyed : false;
    }

    set destroyed(value) {
        if (this._writableState) {
            this._writableState.destroyed = value;
        }
    }
}

function installWritableOptions(stream, options) {
    if (!options) {
        return;
    }
    for (const name of ["write", "writev", "destroy", "final"]) {
        if (typeof options[name] === "function") {
            stream[`_${name}`] = options[name];
        }
    }
    if (options.signal) {
        addAbortSignal(options.signal, stream);
    }
}

class Duplex extends Readable {
    constructor(options) {
        super(options);
        this._writableState = new WritableState(options, this, true);
        installWritableOptions(this, options);
        this.allowHalfOpen = options?.allowHalfOpen !== false;
        if (options?.readable === false) {
            this._readableState.readable = false;
            this._readableState.ended = true;
            this._readableState.endEmitted = true;
        }
        if (options?.writable === false) {
            this._writableState.writable = false;
            this._writableState.ending = true;
            this._writableState.ended = true;
            this._writableState.finished = true;
        }
    }

    get destroyed() {
        return this._readableState.destroyed && this._writableState.destroyed;
    }

    set destroyed(value) {
        this._readableState.destroyed = value;
        this._writableState.destroyed = value;
    }
}

for (const key of Reflect.ownKeys(Writable.prototype)) {
    if (key === "constructor" || key === "destroyed" || key === "pipe"
        || Object.prototype.hasOwnProperty.call(Duplex.prototype, key)) {
        continue;
    }
    if (key === "_destroy" || key === "errored" || key === "closed" || key === "destroy") {
        continue;
    }
    Reflect.defineProperty(Duplex.prototype, key, Reflect.getOwnPropertyDescriptor(Writable.prototype, key));
}

const kCallback = Symbol("kCallback");

function transformFinal(callback) {
    if (typeof this._flush === "function" && !this.destroyed) {
        this._flush((error, data) => {
            if (error) {
                if (callback) {
                    callback(error);
                } else {
                    this.destroy(error);
                }
                return;
            }
            if (data !== null && data !== undefined) {
                this.push(data);
            }
            this.push(null);
            if (callback) {
                callback();
            }
        });
    } else {
        this.push(null);
        if (callback) {
            callback();
        }
    }
}

class Transform extends Duplex {
    constructor(options) {
        super(options);
        this._readableState.sync = false;
        this[kCallback] = null;
        if (options) {
            if (typeof options.transform === "function") {
                this._transform = options.transform;
            }
            if (typeof options.flush === "function") {
                this._flush = options.flush;
            }
        }
        this.on("prefinish", function onPrefinish() {
            if (this._final !== transformFinal) {
                transformFinal.call(this);
            }
        });
    }

    _transform() {
        throw streamError(Error, "ERR_METHOD_NOT_IMPLEMENTED", "The _transform() method is not implemented");
    }

    _write(chunk, encoding, callback) {
        const readableState = this._readableState;
        const writableState = this._writableState;
        const length = readableState.length;
        this._transform(chunk, encoding, (error, value) => {
            if (error) {
                callback(error);
                return;
            }
            if (value !== null && value !== undefined) {
                this.push(value);
            }
            if (readableState.ended) {
                nextTick(callback);
            } else if (writableState.ended || length === readableState.length
                || readableState.length < readableState.highWaterMark) {
                callback();
            } else {
                this[kCallback] = callback;
            }
        });
    }

    _read() {
        if (this[kCallback]) {
            const callback = this[kCallback];
            this[kCallback] = null;
            callback();
        }
    }
}

Transform.prototype._final = transformFinal;

class PassThrough extends Transform {
    _transform(chunk, encoding, callback) {
        callback(null, chunk);
    }
}
