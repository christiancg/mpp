const MAX_HWM = 0x40000000;
const kPaused = Symbol("kPaused");

class ReadableState {
    constructor(options, stream, isDuplex) {
        this.objectMode = Boolean(options?.objectMode || (isDuplex && options?.readableObjectMode));
        this.highWaterMark = getHighWaterMark(options, "readableHighWaterMark", this.objectMode);
        this.buffer = [];
        this.length = 0;
        this.pipes = [];
        this.flowing = null;
        this.ended = false;
        this.endEmitted = false;
        this.reading = false;
        this.constructed = true;
        this.sync = true;
        this.needReadable = false;
        this.emittedReadable = false;
        this.readableListening = false;
        this.resumeScheduled = false;
        this.errorEmitted = false;
        this.emitClose = options?.emitClose !== false;
        this.autoDestroy = options?.autoDestroy !== false;
        this.destroyed = false;
        this.errored = null;
        this.closed = false;
        this.closeEmitted = false;
        this.defaultEncoding = options?.defaultEncoding || "utf8";
        this.readingMore = false;
        this.dataEmitted = false;
        this.decoder = null;
        this.encoding = null;
        this[kPaused] = null;
        if (options?.encoding) {
            this.decoder = new StreamDecoder(options.encoding);
            this.encoding = this.decoder.encoding;
        }
    }
}

function readableAddChunk(stream, chunk, encoding, addToFront) {
    const state = stream._readableState;
    let error;
    if (!state.objectMode) {
        if (typeof chunk === "string") {
            encoding = encoding || state.defaultEncoding;
            if (state.encoding !== encoding) {
                if (addToFront && state.encoding) {
                    chunk = Buffer.from(chunk, encoding).toString(state.encoding);
                } else {
                    chunk = Buffer.from(chunk, encoding);
                    encoding = "";
                }
            }
        } else if (ArrayBuffer.isView(chunk)) {
            chunk = toBuffer(chunk);
            encoding = "";
        } else if (chunk !== null && chunk !== undefined) {
            error = invalidArgType("chunk", "of type string or an instance of Buffer or Uint8Array", chunk);
        }
    }
    if (error) {
        errorOrDestroy(stream, error);
        return false;
    } else if (chunk === null) {
        state.reading = false;
        onEofChunk(stream, state);
    } else if (state.objectMode || (chunk && chunk.length > 0)) {
        if (addToFront) {
            if (state.endEmitted) {
                errorOrDestroy(stream, streamError(Error, "ERR_STREAM_UNSHIFT_AFTER_END_EVENT",
                    "stream.unshift() after end event"));
            } else if (state.destroyed || state.errored) {
                return false;
            } else {
                addChunk(stream, state, chunk, true);
            }
        } else if (state.ended) {
            errorOrDestroy(stream, streamError(Error, "ERR_STREAM_PUSH_AFTER_EOF", "stream.push() after EOF"));
        } else if (state.destroyed || state.errored) {
            return false;
        } else {
            state.reading = false;
            if (state.decoder && !encoding) {
                chunk = state.decoder.write(chunk);
                if (state.objectMode || chunk.length !== 0) {
                    addChunk(stream, state, chunk, false);
                } else {
                    maybeReadMore(stream, state);
                }
            } else {
                addChunk(stream, state, chunk, false);
            }
        }
    } else if (!addToFront) {
        state.reading = false;
        maybeReadMore(stream, state);
    }
    return !state.ended && (state.length < state.highWaterMark || state.length === 0);
}

function addChunk(stream, state, chunk, addToFront) {
    if (state.flowing && state.length === 0 && !state.sync && stream.listenerCount("data") > 0) {
        state.dataEmitted = true;
        stream.emit("data", chunk);
    } else {
        state.length += state.objectMode ? 1 : chunk.length;
        if (addToFront) {
            state.buffer.unshift(chunk);
        } else {
            state.buffer.push(chunk);
        }
        if (state.needReadable) {
            emitReadable(stream);
        }
    }
    maybeReadMore(stream, state);
}

function onEofChunk(stream, state) {
    if (state.ended) {
        return;
    }
    if (state.decoder) {
        const chunk = state.decoder.end();
        if (chunk && chunk.length) {
            state.buffer.push(chunk);
            state.length += state.objectMode ? 1 : chunk.length;
        }
    }
    state.ended = true;
    if (state.sync) {
        emitReadable(stream);
    } else {
        state.needReadable = false;
        state.emittedReadable = true;
        emitReadableNT(stream);
    }
}

function emitReadable(stream) {
    const state = stream._readableState;
    state.needReadable = false;
    if (!state.emittedReadable) {
        state.emittedReadable = true;
        nextTick(emitReadableNT, stream);
    }
}

function emitReadableNT(stream) {
    const state = stream._readableState;
    if (!state.destroyed && !state.errored && (state.length || state.ended)) {
        stream.emit("readable");
        state.emittedReadable = false;
    }
    state.needReadable = !state.flowing && !state.ended && state.length <= state.highWaterMark;
    flow(stream);
}

function maybeReadMore(stream, state) {
    if (!state.readingMore && state.constructed) {
        state.readingMore = true;
        nextTick(() => {
            while (!state.reading && !state.ended
                && (state.length < state.highWaterMark || (state.flowing && state.length === 0))) {
                const length = state.length;
                stream.read(0);
                if (length === state.length) {
                    break;
                }
            }
            state.readingMore = false;
        });
    }
}

function computeNewHighWaterMark(n) {
    if (n > MAX_HWM) {
        throw streamError(RangeError, "ERR_OUT_OF_RANGE", `The value of "size" is out of range. Received ${n}`);
    }
    let mark = n - 1;
    for (let shift = 1; shift <= 16; shift <<= 1) {
        mark |= mark >>> shift;
    }
    return mark + 1;
}

function howMuchToRead(n, state) {
    if (n <= 0 || (state.length === 0 && state.ended)) {
        return 0;
    }
    if (state.objectMode) {
        return 1;
    }
    if (Number.isNaN(n)) {
        return (state.flowing || !state.decoder) && state.length ? state.buffer[0].length : state.length;
    }
    if (n <= state.length) {
        return n;
    }
    return state.ended ? state.length : 0;
}

function fromList(n, state) {
    if (state.length === 0) {
        return null;
    }
    if (state.objectMode) {
        return state.buffer.shift();
    }
    if (!n || n >= state.length) {
        const all = state.decoder ? state.buffer.join("") : state.buffer.length === 1 ? state.buffer[0]
            : Buffer.concat(state.buffer, state.length);
        state.buffer = [];
        return all;
    }
    const first = state.buffer[0];
    if (n < first.length) {
        state.buffer[0] = first.slice(n);
        return first.slice(0, n);
    }
    if (n === first.length) {
        return state.buffer.shift();
    }
    if (state.decoder) {
        let out = "";
        while (out.length < n) {
            const head = state.buffer[0];
            const take = Math.min(n - out.length, head.length);
            out += head.slice(0, take);
            if (take === head.length) {
                state.buffer.shift();
            } else {
                state.buffer[0] = head.slice(take);
            }
        }
        return out;
    }
    const out = Buffer.allocUnsafe(n);
    let filled = 0;
    while (filled < n) {
        const head = state.buffer[0];
        const take = Math.min(n - filled, head.length);
        out.set(head.subarray(0, take), filled);
        filled += take;
        if (take === head.length) {
            state.buffer.shift();
        } else {
            state.buffer[0] = head.subarray(take);
        }
    }
    return out;
}

function endReadable(stream) {
    const state = stream._readableState;
    if (!state.endEmitted) {
        state.ended = true;
        nextTick(endReadableNT, state, stream);
    }
}

function endReadableNT(state, stream) {
    if (!state.errored && !state.closeEmitted && !state.endEmitted && state.length === 0) {
        state.endEmitted = true;
        stream.emit("end");
        if (stream.writable && stream.allowHalfOpen === false) {
            nextTick(() => stream.end());
        } else if (state.autoDestroy) {
            const writableState = stream._writableState;
            if (!writableState || (writableState.autoDestroy
                && (writableState.finished || writableState.writable === false))) {
                stream.destroy();
            }
        }
    }
}

function flow(stream) {
    const state = stream._readableState;
    let flowing = state.flowing;
    while (flowing) {
        flowing = stream.read() !== null && state.flowing;
    }
}

function resumeNT(stream, state) {
    if (!state.reading) {
        stream.read(0);
    }
    state.resumeScheduled = false;
    stream.emit("resume");
    flow(stream);
    if (state.flowing && !state.reading) {
        stream.read(0);
    }
}

function updateReadableListening(stream) {
    const state = stream._readableState;
    state.readableListening = stream.listenerCount("readable") > 0;
    if (state.resumeScheduled && state[kPaused] === false) {
        state.flowing = true;
    } else if (stream.listenerCount("data") > 0) {
        stream.resume();
    } else if (!state.readableListening) {
        state.flowing = null;
    }
}
