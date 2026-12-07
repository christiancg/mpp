class Readable extends Stream {
    constructor(options) {
        super(options);
        const isDuplex = this instanceof Duplex;
        this._readableState = new ReadableState(options, this, isDuplex);
        if (options) {
            if (typeof options.read === "function") {
                this._read = options.read;
            }
            if (typeof options.destroy === "function") {
                this._destroy = options.destroy;
            }
            if (options.signal) {
                addAbortSignal(options.signal, this);
            }
        }
    }

    _read() {
        throw streamError(Error, "ERR_METHOD_NOT_IMPLEMENTED", "The _read() method is not implemented");
    }

    _destroy(error, callback) {
        callback(error);
    }

    destroy(error, callback) {
        return destroyStream.call(this, error, callback);
    }

    push(chunk, encoding) {
        return readableAddChunk(this, chunk, encoding, false);
    }

    unshift(chunk, encoding) {
        return readableAddChunk(this, chunk, encoding, true);
    }

    isPaused() {
        const state = this._readableState;
        return state[kPaused] === true || state.flowing === false;
    }

    setEncoding(encoding) {
        const decoder = new StreamDecoder(encoding);
        const state = this._readableState;
        state.decoder = decoder;
        state.encoding = decoder.encoding;
        let content = "";
        for (const data of state.buffer) {
            content += decoder.write(data);
        }
        state.buffer = content === "" ? [] : [content];
        state.length = content.length;
        return this;
    }

    read(n) {
        n = n === undefined ? NaN : Number.isInteger(n) ? n : Number.parseInt(n, 10);
        const state = this._readableState;
        const original = n;
        if (n > state.highWaterMark) {
            state.highWaterMark = computeNewHighWaterMark(n);
        }
        if (n !== 0) {
            state.emittedReadable = false;
        }
        if (n === 0 && state.needReadable && ((state.highWaterMark !== 0 ? state.length >= state.highWaterMark
            : state.length > 0) || state.ended)) {
            if (state.length === 0 && state.ended) {
                endReadable(this);
            } else {
                emitReadable(this);
            }
            return null;
        }
        n = howMuchToRead(n, state);
        if (n === 0 && state.ended) {
            if (state.length === 0) {
                endReadable(this);
            }
            return null;
        }
        const wantsRead = state.needReadable || state.length === 0 || state.length - n < state.highWaterMark;
        const canRead = !(state.ended || state.reading || state.destroyed || state.errored || !state.constructed);
        if (canRead && wantsRead) {
            state.reading = true;
            state.sync = true;
            if (state.length === 0) {
                state.needReadable = true;
            }
            try {
                this._read(state.highWaterMark);
            } catch (error) {
                errorOrDestroy(this, error);
            }
            state.sync = false;
            if (!state.reading) {
                n = howMuchToRead(original, state);
            }
        }
        let result = n > 0 ? fromList(n, state) : null;
        if (result === null) {
            state.needReadable = state.length <= state.highWaterMark;
            n = 0;
        } else {
            state.length -= state.objectMode ? 1 : n;
        }
        if (state.length === 0) {
            if (!state.ended) {
                state.needReadable = true;
            }
            if (original !== n && state.ended) {
                endReadable(this);
            }
        }
        if (result !== null && !state.errorEmitted && !state.closeEmitted) {
            state.dataEmitted = true;
            this.emit("data", result);
        }
        return result;
    }

    on(event, listener) {
        const result = super.on(event, listener);
        const state = this._readableState;
        if (event === "data") {
            state.readableListening = this.listenerCount("readable") > 0;
            if (state.flowing !== false) {
                this.resume();
            }
        } else if (event === "readable" && !state.endEmitted && !state.readableListening) {
            state.readableListening = state.needReadable = true;
            state.flowing = false;
            state.emittedReadable = false;
            if (state.length) {
                emitReadable(this);
            } else if (!state.reading) {
                nextTick(() => this.read(0));
            }
        }
        return result;
    }

    removeListener(event, listener) {
        const result = super.removeListener(event, listener);
        if (event === "readable") {
            nextTick(updateReadableListening, this);
        }
        return result;
    }

    removeAllListeners(event) {
        const result = super.removeAllListeners(event);
        if (event === "readable" || event === undefined) {
            nextTick(updateReadableListening, this);
        }
        return result;
    }

    resume() {
        const state = this._readableState;
        if (!state.flowing) {
            state.flowing = !state.readableListening;
            if (!state.resumeScheduled) {
                state.resumeScheduled = true;
                nextTick(resumeNT, this, state);
            }
        }
        state[kPaused] = false;
        return this;
    }

    pause() {
        const state = this._readableState;
        if (state.flowing !== false) {
            state.flowing = false;
            this.emit("pause");
        }
        state[kPaused] = true;
        return this;
    }

    pipe(destination, options) {
        const source = this;
        const state = this._readableState;
        state.pipes.push(destination);
        const doEnd = options?.end !== false;
        const endFn = doEnd ? () => destination.end() : unpipe;
        if (state.endEmitted) {
            nextTick(endFn);
        } else {
            source.once("end", endFn);
        }
        function unpipe() {
            cleanup();
        }
        const ondrain = () => {
            if (source.isPaused() && state.pipes.includes(destination)) {
                source.resume();
            }
        };
        const ondata = (chunk) => {
            if (destination.write(chunk) === false) {
                source.pause();
                destination.once("drain", ondrain);
            }
        };
        const onerror = (error) => {
            cleanup();
            destination.removeListener("error", onerror);
            if (destination.listenerCount("error") === 0) {
                const writableState = destination._writableState;
                if (writableState && !writableState.errorEmitted) {
                    errorOrDestroy(destination, error);
                } else {
                    destination.emit("error", error);
                }
            }
        };
        const onclose = () => {
            destination.removeListener("finish", onfinish);
            cleanup();
        };
        const onfinish = () => {
            destination.removeListener("close", onclose);
            cleanup();
        };
        function cleanup() {
            destination.removeListener("close", onclose);
            destination.removeListener("finish", onfinish);
            destination.removeListener("drain", ondrain);
            destination.removeListener("error", onerror);
            source.removeListener("end", endFn);
            source.removeListener("data", ondata);
            source.unpipe(destination);
        }
        source.on("data", ondata);
        destination.prependListener("error", onerror);
        destination.once("close", onclose);
        destination.once("finish", onfinish);
        destination.emit("pipe", source);
        if (destination.writableNeedDrain === true) {
            source.pause();
            destination.once("drain", ondrain);
        } else if (!state.flowing) {
            source.resume();
        }
        return destination;
    }

    unpipe(destination) {
        const state = this._readableState;
        const targets = destination === undefined ? state.pipes.splice(0) : state.pipes.includes(destination)
            ? state.pipes.splice(state.pipes.indexOf(destination), 1) : [];
        if (state.pipes.length === 0) {
            this.pause();
        }
        for (const target of targets) {
            target.emit("unpipe", this, { hasUnpiped: false });
        }
        return this;
    }

    [Symbol.asyncIterator]() {
        return readableIterator(this, undefined);
    }

    iterator(options) {
        if (options !== undefined && (options === null || typeof options !== "object" || Array.isArray(options))) {
            throw invalidArgType("options", "of type object", options);
        }
        return readableIterator(this, options);
    }

    get readable() {
        const state = this._readableState;
        return Boolean(state && state.readable !== false && !state.destroyed && !state.errorEmitted
            && !state.endEmitted);
    }

    set readable(value) {
        if (this._readableState) {
            this._readableState.readable = Boolean(value);
        }
    }

    get readableFlowing() {
        return this._readableState.flowing;
    }

    set readableFlowing(value) {
        this._readableState.flowing = value;
    }

    get readableHighWaterMark() {
        return this._readableState.highWaterMark;
    }

    get readableLength() {
        return this._readableState.length;
    }

    get readableObjectMode() {
        return this._readableState.objectMode;
    }

    get readableEncoding() {
        return this._readableState.encoding;
    }

    get readableEnded() {
        return this._readableState.endEmitted;
    }

    get readableDidRead() {
        return this._readableState.dataEmitted;
    }

    get readableAborted() {
        const state = this._readableState;
        return Boolean(state.readable !== false && (state.destroyed || state.errored) && !state.endEmitted);
    }

    get readableBuffer() {
        return this._readableState.buffer;
    }

    get destroyed() {
        return this._readableState.destroyed;
    }

    set destroyed(value) {
        this._readableState.destroyed = value;
    }

    get errored() {
        return this._readableState.errored;
    }

    get closed() {
        return this._readableState.closed;
    }

    static from(iterable, options) {
        return readableFrom(iterable, options);
    }
}

async function* readableIterator(stream, options) {
    let callback = () => undefined;
    const next = function next(resolve) {
        if (this === stream) {
            callback();
            callback = () => undefined;
        } else {
            callback = resolve;
        }
    };
    stream.on("readable", next);
    let error;
    const cleanup = finished(stream, { writable: false }, (finishError) => {
        error = finishError ? (error ?? finishError) : null;
        callback();
        callback = () => undefined;
    });
    try {
        while (true) {
            const chunk = stream.destroyed ? null : stream.read();
            if (chunk !== null) {
                yield chunk;
            } else if (error) {
                break;
            } else if (error === null) {
                return;
            } else {
                await new Promise(next);
            }
        }
    } catch (thrown) {
        error = error ?? thrown;
    } finally {
        if ((error || options?.destroyOnReturn !== false)
            && (error === undefined || stream._readableState.autoDestroy)) {
            stream.destroy(null);
        } else {
            stream.off("readable", next);
            cleanup();
        }
    }
    throw error;
}
