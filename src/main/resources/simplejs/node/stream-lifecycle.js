function streamStates(stream) {
    return { r: stream._readableState, w: stream._writableState };
}

function checkError(error, w, r) {
    if (error) {
        if (w && !w.errored) {
            w.errored = error;
        }
        if (r && !r.errored) {
            r.errored = error;
        }
    }
}

function emitCloseNT(self) {
    const { r, w } = streamStates(self);
    if (w) {
        w.closeEmitted = true;
    }
    if (r) {
        r.closeEmitted = true;
    }
    if ((w && w.emitClose) || (r && r.emitClose)) {
        self.emit("close");
    }
}

function emitErrorNT(self, error) {
    const { r, w } = streamStates(self);
    if ((w && w.errorEmitted) || (r && r.errorEmitted)) {
        return;
    }
    if (w) {
        w.errorEmitted = true;
    }
    if (r) {
        r.errorEmitted = true;
    }
    self.emit("error", error);
}

function destroyStream(error, callback) {
    const { r, w } = streamStates(this);
    if ((w && w.destroyed) || (r && r.destroyed)) {
        if (typeof callback === "function") {
            callback();
        }
        return this;
    }
    checkError(error, w, r);
    if (w) {
        w.destroyed = true;
    }
    if (r) {
        r.destroyed = true;
    }
    let called = false;
    const onDestroy = (destroyError) => {
        if (called) {
            return;
        }
        called = true;
        const states = streamStates(this);
        checkError(destroyError, states.w, states.r);
        if (states.w) {
            states.w.closed = true;
        }
        if (states.r) {
            states.r.closed = true;
        }
        if (typeof callback === "function") {
            callback(destroyError);
        }
        if (destroyError) {
            nextTick(() => {
                emitErrorNT(this, destroyError);
                emitCloseNT(this);
            });
        } else {
            nextTick(emitCloseNT, this);
        }
    };
    try {
        this._destroy(error || null, onDestroy);
    } catch (thrown) {
        onDestroy(thrown);
    }
    return this;
}

function errorOrDestroy(stream, error, sync) {
    const { r, w } = streamStates(stream);
    if ((w && w.destroyed) || (r && r.destroyed)) {
        return;
    }
    if ((r && r.autoDestroy) || (w && w.autoDestroy)) {
        stream.destroy(error);
    } else if (error) {
        checkError(error, w, r);
        if (sync) {
            nextTick(emitErrorNT, stream, error);
        } else {
            emitErrorNT(stream, error);
        }
    }
}

function isReadableNodeStream(stream) {
    return Boolean(stream && typeof stream.pipe === "function" && typeof stream.on === "function"
        && (!stream._writableState || stream._readableState?.readable !== false)
        && (!stream._writableState || stream._readableState));
}

function isWritableNodeStream(stream) {
    return Boolean(stream && typeof stream.write === "function" && typeof stream.on === "function"
        && (!stream._readableState || stream._writableState?.writable !== false));
}

function isNodeStream(stream) {
    return Boolean(stream && (stream._readableState || stream._writableState
        || (typeof stream.write === "function" && typeof stream.on === "function")
        || (typeof stream.pipe === "function" && typeof stream.on === "function")));
}

function finished(stream, options, callback) {
    if (typeof options === "function") {
        callback = options;
        options = {};
    }
    options ??= {};
    if (typeof callback !== "function") {
        throw invalidArgType("callback", "of type function", callback);
    }
    let done = false;
    const onceCallback = (error) => {
        if (!done) {
            done = true;
            callback.call(stream, error);
        }
    };
    const r = stream._readableState;
    const w = stream._writableState;
    const readable = options.readable ?? isReadableNodeStream(stream);
    const writable = options.writable ?? isWritableNodeStream(stream);
    let readableFinished = Boolean(r && (r.endEmitted || (r.ended && r.length === 0 && r.endEmitted)));
    let writableFinished = Boolean(w && w.finished);
    const onfinish = () => {
        writableFinished = true;
        if (!readable || readableFinished) {
            onceCallback();
        }
    };
    const onend = () => {
        readableFinished = true;
        if (!writable || writableFinished) {
            onceCallback();
        }
    };
    const onerror = (error) => onceCallback(error);
    const onclose = () => {
        if (readable && !readableFinished && !(r?.endEmitted)) {
            onceCallback(r?.errored || w?.errored || prematureClose());
            return;
        }
        if (writable && !writableFinished && !(w?.finished)) {
            onceCallback(w?.errored || r?.errored || prematureClose());
            return;
        }
        onceCallback();
    };
    stream.on("end", onend);
    stream.on("finish", onfinish);
    if (options.error !== false) {
        stream.on("error", onerror);
    }
    stream.on("close", onclose);
    const cleanup = () => {
        callback = () => undefined;
        stream.removeListener("end", onend);
        stream.removeListener("finish", onfinish);
        stream.removeListener("error", onerror);
        stream.removeListener("close", onclose);
    };
    const errored = r?.errored || w?.errored;
    if ((r?.closed || w?.closed) && (r?.closeEmitted || w?.closeEmitted)) {
        nextTick(() => onceCallback(errored || ((readable && !readableFinished) || (writable && !writableFinished)
            ? prematureClose() : undefined)));
    } else if (readable && readableFinished && (!writable || writableFinished)) {
        nextTick(onceCallback);
    }
    if (options.signal) {
        const signal = options.signal;
        const onAbort = () => {
            const aborted = abortError(signal.reason);
            cleanup();
            callback.call(stream, aborted);
        };
        if (signal.aborted) {
            nextTick(onAbort);
        } else {
            signal.addEventListener("abort", onAbort, { once: true });
        }
    }
    return cleanup;
}

function prematureClose() {
    return streamError(Error, "ERR_STREAM_PREMATURE_CLOSE", "Premature close");
}

function finishedPromise(stream, options) {
    return new Promise((resolve, reject) => {
        finished(stream, options, (error) => (error ? reject(error) : resolve()));
    });
}
