const kOnFinished = Symbol("kOnFinished");
const noop = () => undefined;

class WritableState {
    constructor(options, stream, isDuplex) {
        this.objectMode = Boolean(options?.objectMode || (isDuplex && options?.writableObjectMode));
        this.highWaterMark = getHighWaterMark(options, "writableHighWaterMark", this.objectMode);
        this.finalCalled = false;
        this.needDrain = false;
        this.ending = false;
        this.ended = false;
        this.finished = false;
        this.destroyed = false;
        this.decodeStrings = options?.decodeStrings !== false;
        this.defaultEncoding = options?.defaultEncoding || "utf8";
        this.length = 0;
        this.writing = false;
        this.corked = 0;
        this.sync = true;
        this.bufferProcessing = false;
        this.onwrite = (error) => onwrite(stream, error);
        this.writecb = null;
        this.writelen = 0;
        this.afterWriteTickInfo = null;
        this.buffered = [];
        this.bufferedIndex = 0;
        this.allBuffers = true;
        this.allNoop = true;
        this.pendingcb = 0;
        this.constructed = true;
        this.prefinished = false;
        this.errorEmitted = false;
        this.emitClose = options?.emitClose !== false;
        this.autoDestroy = options?.autoDestroy !== false;
        this.errored = null;
        this.closed = false;
        this.closeEmitted = false;
        this[kOnFinished] = [];
    }
}

function writeAfterEnd() {
    return streamError(Error, "ERR_STREAM_WRITE_AFTER_END", "write after end");
}

function destroyedError(method) {
    return streamError(Error, "ERR_STREAM_DESTROYED", `Cannot call ${method} after a stream was destroyed`);
}

function writeChunk(stream, chunk, encoding, callback) {
    const state = stream._writableState;
    if (typeof encoding === "function") {
        callback = encoding;
        encoding = state.defaultEncoding;
    } else {
        if (!encoding) {
            encoding = state.defaultEncoding;
        } else if (encoding !== "buffer" && !Buffer.isEncoding(encoding)) {
            throw streamError(TypeError, "ERR_UNKNOWN_ENCODING", `Unknown encoding: ${encoding}`);
        }
        if (typeof callback !== "function") {
            callback = noop;
        }
    }
    if (chunk === null) {
        throw streamError(TypeError, "ERR_STREAM_NULL_VALUES", "May not write null values to stream");
    } else if (!state.objectMode) {
        if (typeof chunk === "string") {
            if (state.decodeStrings !== false) {
                chunk = Buffer.from(chunk, encoding);
                encoding = "buffer";
            }
        } else if (chunk instanceof Uint8Array) {
            chunk = toBuffer(chunk);
            encoding = "buffer";
        } else {
            throw invalidArgType("chunk", "of type string or an instance of Buffer or Uint8Array", chunk);
        }
    }
    let error;
    if (state.ending) {
        error = writeAfterEnd();
    } else if (state.destroyed) {
        error = destroyedError("write");
    }
    if (error) {
        nextTick(callback, error);
        errorOrDestroy(stream, error, true);
        return error;
    }
    state.pendingcb++;
    return writeOrBuffer(stream, state, chunk, encoding, callback);
}

function writeOrBuffer(stream, state, chunk, encoding, callback) {
    const length = state.objectMode ? 1 : chunk.length;
    state.length += length;
    const result = state.length < state.highWaterMark;
    if (!result) {
        state.needDrain = true;
    }
    if (state.writing || state.corked || state.errored || !state.constructed) {
        state.buffered.push({ chunk, encoding, callback });
        if (state.allBuffers && encoding !== "buffer") {
            state.allBuffers = false;
        }
        if (state.allNoop && callback !== noop) {
            state.allNoop = false;
        }
    } else {
        state.writelen = length;
        state.writecb = callback;
        state.writing = true;
        state.sync = true;
        stream._write(chunk, encoding, state.onwrite);
        state.sync = false;
    }
    return result && !state.errored && !state.destroyed;
}

function doWrite(stream, state, writev, length, chunk, encoding, callback) {
    state.writelen = length;
    state.writecb = callback;
    state.writing = true;
    state.sync = true;
    if (state.destroyed) {
        state.onwrite(destroyedError("write"));
    } else if (writev) {
        stream._writev(chunk, state.onwrite);
    } else {
        stream._write(chunk, encoding, state.onwrite);
    }
    state.sync = false;
}

function onwrite(stream, error) {
    const state = stream._writableState;
    const sync = state.sync;
    const callback = state.writecb;
    if (typeof callback !== "function") {
        errorOrDestroy(stream, streamError(Error, "ERR_MULTIPLE_CALLBACK", "Callback called multiple times"));
        return;
    }
    state.writing = false;
    state.writecb = null;
    state.length -= state.writelen;
    state.writelen = 0;
    if (error) {
        if (!state.errored) {
            state.errored = error;
        }
        if (stream._readableState && !stream._readableState.errored) {
            stream._readableState.errored = error;
        }
        if (sync) {
            nextTick(onwriteError, stream, state, error, callback);
        } else {
            onwriteError(stream, state, error, callback);
        }
        return;
    }
    if (state.buffered.length > state.bufferedIndex) {
        clearBuffer(stream, state);
    }
    if (sync) {
        if (state.afterWriteTickInfo !== null && state.afterWriteTickInfo.callback === callback) {
            state.afterWriteTickInfo.count++;
        } else {
            state.afterWriteTickInfo = { count: 1, callback, stream, state };
            nextTick((info) => {
                info.state.afterWriteTickInfo = null;
                afterWrite(info.stream, info.state, info.count, info.callback);
            }, state.afterWriteTickInfo);
        }
    } else {
        afterWrite(stream, state, 1, callback);
    }
}

function onwriteError(stream, state, error, callback) {
    --state.pendingcb;
    callback(error);
    errorBuffer(state);
    errorOrDestroy(stream, error);
}

function afterWrite(stream, state, count, callback) {
    const needDrain = !state.ending && !stream.destroyed && state.length === 0 && state.needDrain;
    if (needDrain) {
        state.needDrain = false;
        stream.emit("drain");
    }
    while (count-- > 0) {
        state.pendingcb--;
        callback(null);
    }
    if (state.destroyed) {
        errorBuffer(state);
    }
    finishMaybe(stream, state);
}

function errorBuffer(state) {
    if (state.writing) {
        return;
    }
    for (let n = state.bufferedIndex; n < state.buffered.length; ++n) {
        const { chunk, callback } = state.buffered[n];
        state.length -= state.objectMode ? 1 : chunk.length;
        callback(state.errored ?? destroyedError("write"));
    }
    for (const callback of state[kOnFinished].splice(0)) {
        callback(state.errored ?? destroyedError("end"));
    }
    state.buffered = [];
    state.bufferedIndex = 0;
    state.allBuffers = true;
    state.allNoop = true;
}

function clearBuffer(stream, state) {
    if (state.corked || state.bufferProcessing || state.destroyed || !state.constructed) {
        return;
    }
    const { buffered, bufferedIndex, objectMode } = state;
    const bufferedLength = buffered.length - bufferedIndex;
    if (!bufferedLength) {
        return;
    }
    let i = bufferedIndex;
    state.bufferProcessing = true;
    if (bufferedLength > 1 && stream._writev) {
        state.pendingcb -= bufferedLength - 1;
        const callback = state.allNoop ? noop : (error) => {
            for (let n = i; n < buffered.length; ++n) {
                buffered[n].callback(error);
            }
        };
        const chunks = state.allNoop && i === 0 ? buffered : buffered.slice(i);
        chunks.allBuffers = state.allBuffers;
        doWrite(stream, state, true, state.length, chunks, "", callback);
        state.buffered = [];
        state.bufferedIndex = 0;
        state.allBuffers = true;
        state.allNoop = true;
    } else {
        do {
            const { chunk, encoding, callback } = buffered[i];
            buffered[i++] = null;
            doWrite(stream, state, false, objectMode ? 1 : chunk.length, chunk, encoding, callback);
        } while (i < buffered.length && !state.writing);
        if (i === buffered.length) {
            state.buffered = [];
            state.bufferedIndex = 0;
            state.allBuffers = true;
            state.allNoop = true;
        } else {
            state.bufferedIndex = i;
        }
    }
    state.bufferProcessing = false;
}

function needFinish(state) {
    return state.ending && !state.destroyed && state.constructed && state.length === 0 && !state.errored
        && state.buffered.length === 0 && !state.finished && !state.writing && !state.errorEmitted
        && !state.closeEmitted;
}

function callFinal(stream, state) {
    let called = false;
    const onFinish = (error) => {
        if (called) {
            errorOrDestroy(stream, error ?? streamError(Error, "ERR_MULTIPLE_CALLBACK",
                "Callback called multiple times"));
            return;
        }
        called = true;
        state.pendingcb--;
        if (error) {
            for (const callback of state[kOnFinished].splice(0)) {
                callback(error);
            }
            errorOrDestroy(stream, error, state.sync);
        } else if (needFinish(state)) {
            state.prefinished = true;
            stream.emit("prefinish");
            state.pendingcb++;
            nextTick(finish, stream, state);
        }
    };
    state.sync = true;
    state.pendingcb++;
    try {
        stream._final(onFinish);
    } catch (error) {
        onFinish(error);
    }
    state.sync = false;
}

function prefinish(stream, state) {
    if (!state.prefinished && !state.finalCalled) {
        if (typeof stream._final === "function" && !state.destroyed) {
            state.finalCalled = true;
            callFinal(stream, state);
        } else {
            state.prefinished = true;
            stream.emit("prefinish");
        }
    }
}

function finishMaybe(stream, state, sync) {
    if (needFinish(state)) {
        prefinish(stream, state);
        if (state.pendingcb === 0) {
            if (sync) {
                state.pendingcb++;
                nextTick(() => {
                    if (needFinish(state)) {
                        finish(stream, state);
                    } else {
                        state.pendingcb--;
                    }
                });
            } else if (needFinish(state)) {
                state.pendingcb++;
                finish(stream, state);
            }
        }
    }
}

function finish(stream, state) {
    state.pendingcb--;
    state.finished = true;
    for (const callback of state[kOnFinished].splice(0)) {
        callback(null);
    }
    stream.emit("finish");
    if (state.autoDestroy) {
        const readableState = stream._readableState;
        if (!readableState || (readableState.autoDestroy
            && (readableState.endEmitted || readableState.readable === false))) {
            stream.destroy();
        }
    }
}
