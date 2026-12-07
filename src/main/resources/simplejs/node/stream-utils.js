function readableFrom(iterable, options) {
    if (typeof iterable === "string" || iterable instanceof Buffer) {
        return new Readable({
            objectMode: true, ...options,
            read() {
                this.push(iterable);
                this.push(null);
            },
        });
    }
    let iterator;
    let isAsync;
    if (iterable && typeof iterable[Symbol.asyncIterator] === "function") {
        isAsync = true;
        iterator = iterable[Symbol.asyncIterator]();
    } else if (iterable && typeof iterable[Symbol.iterator] === "function") {
        isAsync = false;
        iterator = iterable[Symbol.iterator]();
    } else {
        throw invalidArgType("iterable", "an instance of Iterable", iterable);
    }
    const readable = new Readable({ objectMode: true, highWaterMark: 1, ...options });
    let reading = false;
    readable._read = function read() {
        if (!reading) {
            reading = true;
            next();
        }
    };
    readable._destroy = function destroy(error, callback) {
        close(error).then(() => nextTick(callback, error), (closeError) => nextTick(callback, closeError || error));
    };
    async function close(error) {
        if (error !== undefined && error !== null && typeof iterator.throw === "function") {
            const { value, done } = await iterator.throw(error);
            await value;
            if (done) {
                return;
            }
        }
        if (typeof iterator.return === "function") {
            const { value } = await iterator.return();
            await value;
        }
    }
    async function next() {
        try {
            for (;;) {
                const { value, done } = isAsync ? await iterator.next() : iterator.next();
                if (done) {
                    readable.push(null);
                    return;
                }
                const resolved = value && typeof value.then === "function" ? await value : value;
                if (resolved === null) {
                    reading = false;
                    readable.destroy(streamError(TypeError, "ERR_STREAM_NULL_VALUES",
                        "May not write null values to stream"));
                    return;
                }
                if (!readable.push(resolved)) {
                    reading = false;
                    return;
                }
            }
        } catch (error) {
            readable.destroy(error);
        }
    }
    return readable;
}

function addAbortSignal(signal, stream) {
    if (!signal || typeof signal.aborted !== "boolean") {
        throw invalidArgType("signal", "an instance of AbortSignal", signal);
    }
    const onAbort = () => stream.destroy(abortError(signal.reason));
    if (signal.aborted) {
        onAbort();
    } else {
        signal.addEventListener("abort", onAbort, { once: true });
        finished(stream, () => signal.removeEventListener("abort", onAbort));
    }
    return stream;
}

function isIterable(value) {
    return value !== null && value !== undefined
        && (typeof value[Symbol.asyncIterator] === "function" || typeof value[Symbol.iterator] === "function");
}

function asAsyncIterable(value) {
    if (isReadableNodeStream(value)) {
        return readableIterator(value, undefined);
    }
    return value;
}

async function pumpToNode(iterable, writable, finish, end) {
    let error;
    try {
        for await (const chunk of iterable) {
            if (!writable.write(chunk)) {
                await new Promise((resolve) => writable.once("drain", resolve));
            }
        }
        if (end) {
            writable.end();
        }
        await finishedPromise(writable, { readable: false });
    } catch (thrown) {
        error = thrown;
        writable.destroy(error);
    }
    finish(error);
}

function pipelineImpl(streams, callback) {
    let error;
    let finishCount = 0;
    let value;
    let done = false;
    const destroys = [];
    const finishImpl = (finishError, final) => {
        if (finishError && (!error || error.code === "ERR_STREAM_PREMATURE_CLOSE")) {
            error = finishError;
        }
        if (!error && !final) {
            return;
        }
        while (destroys.length) {
            destroys.shift()(error);
        }
        if (final && !done) {
            done = true;
            nextTick(callback, error, value);
        }
    };
    const finish = (finishError) => finishImpl(finishError, --finishCount === 0);
    let current;
    for (let i = 0; i < streams.length; i++) {
        const stream = streams[i];
        const reading = i < streams.length - 1;
        const writing = i > 0;
        if (isNodeStream(stream)) {
            let closed = false;
            stream.on("close", () => {
                closed = true;
            });
            destroys.push((destroyError) => {
                if (!closed) {
                    closed = true;
                    stream.destroy(destroyError || destroyedError("pipe"));
                }
            });
            if (reading && writing) {
                finishCount++;
                finished(stream, { readable: true, writable: true }, finish);
            }
        }
        if (i === 0) {
            if (typeof stream === "function") {
                current = stream({ signal: undefined });
            } else if (isIterable(stream) || isReadableNodeStream(stream)) {
                current = stream;
            } else {
                throw invalidArgType("source", "a Stream, Iterable, AsyncIterable or Function", stream);
            }
            if (isReadableNodeStream(current) && !reading) {
                finishCount++;
                finished(current, finish);
            }
        } else if (typeof stream === "function") {
            current = stream(asAsyncIterable(current), { signal: undefined });
            if (!reading) {
                finishCount++;
                Promise.resolve(current).then((result) => {
                    value = result;
                    finish();
                }, finish);
            }
        } else if (isNodeStream(stream)) {
            if (isReadableNodeStream(current)) {
                finishCount += 2;
                const source = current;
                finished(source, { readable: true, writable: false }, finish);
                finished(stream, { readable: false, writable: true }, finish);
                source.pipe(stream);
            } else if (isIterable(current)) {
                finishCount++;
                pumpToNode(current, stream, finish, true);
            } else {
                throw invalidArgType("val", "an AsyncIterable or a Stream", current);
            }
            current = stream;
        } else {
            throw invalidArgType("stream", "a Stream or a function", stream);
        }
    }
    return current;
}

function pipeline(...streams) {
    const callback = streams.pop();
    if (typeof callback !== "function") {
        throw invalidArgType("callback", "of type function", callback);
    }
    if (streams.length === 1 && Array.isArray(streams[0])) {
        streams = streams[0];
    }
    if (streams.length < 2) {
        throw streamError(TypeError, "ERR_MISSING_ARGS", 'The "streams" argument must be specified');
    }
    return pipelineImpl(streams, callback);
}

function pipelinePromise(...streams) {
    return new Promise((resolve, reject) => {
        const last = streams.at(-1);
        if (last && typeof last === "object" && !isNodeStream(last) && !isIterable(last)) {
            streams.pop();
        }
        pipeline(...streams, (error, value) => (error ? reject(error) : resolve(value)));
    });
}

function readableFromWeb(webStream, options = {}) {
    const reader = webStream.getReader();
    return new Readable({
        objectMode: options.objectMode, highWaterMark: options.highWaterMark, encoding: options.encoding,
        signal: options.signal,
        read() {
            reader.read().then(({ value, done }) => {
                this.push(done ? null : value instanceof Uint8Array && !options.objectMode ? toBuffer(value) : value);
            }, (error) => this.destroy(error));
        },
        destroy(error, callback) {
            reader.cancel(error ?? undefined).then(() => callback(error), (cancelError) => callback(cancelError || error));
        },
    });
}

function readableToWeb(readable) {
    if (!isReadableNodeStream(readable)) {
        throw invalidArgType("streamReadable", "an instance of stream.Readable", readable);
    }
    return new ReadableStream({
        start(controller) {
            readable.on("data", (chunk) => {
                controller.enqueue(chunk);
                if (controller.desiredSize <= 0) {
                    readable.pause();
                }
            });
            readable.once("end", () => controller.close());
            readable.once("error", (error) => controller.error(error));
            readable.pause();
        },
        pull() {
            readable.resume();
        },
        cancel(reason) {
            readable.destroy(reason);
        },
    }, { highWaterMark: readable.readableHighWaterMark });
}

function writableFromWeb(webStream, options = {}) {
    const writer = webStream.getWriter();
    return new Writable({
        objectMode: options.objectMode, highWaterMark: options.highWaterMark, decodeStrings: options.decodeStrings,
        write(chunk, encoding, callback) {
            writer.ready.then(() => writer.write(chunk)).then(() => callback(), callback);
        },
        final(callback) {
            writer.close().then(() => callback(), callback);
        },
        destroy(error, callback) {
            (error ? writer.abort(error) : Promise.resolve()).then(() => callback(error), () => callback(error));
        },
    });
}

function writableToWeb(writable) {
    if (!isWritableNodeStream(writable)) {
        throw invalidArgType("streamWritable", "an instance of stream.Writable", writable);
    }
    return new WritableStream({
        write(chunk) {
            return new Promise((resolve, reject) => {
                writable.write(chunk, (error) => (error ? reject(error) : resolve()));
            });
        },
        close() {
            return new Promise((resolve, reject) => {
                writable.end((error) => (error ? reject(error) : resolve()));
            });
        },
        abort(reason) {
            writable.destroy(reason);
        },
    });
}

function helperFunction(fn) {
    if (typeof fn !== "function") {
        throw invalidArgType("fn", "of type function or an instance of AsyncFunction", fn);
    }
}

function helperOptions(options) {
    if (options !== null && options !== undefined && (typeof options !== "object" || Array.isArray(options))) {
        throw invalidArgType("options", "of type object", options);
    }
}

function helperCount(number, options) {
    helperOptions(options);
    const count = Number(number);
    if (Number.isNaN(count)) {
        return 0;
    }
    if (count < 0) {
        throw streamError(RangeError, "ERR_OUT_OF_RANGE",
            `The value of "number" is out of range. It must be >= 0. Received ${count}`);
    }
    return Math.trunc(count);
}

const iteratorHelpers = {
    map(fn, options) {
        helperFunction(fn);
        helperOptions(options);
        const source = this;
        return Readable.from((async function* mapped() {
            for await (const chunk of source) {
                yield await fn(chunk);
            }
        })());
    },
    filter(fn, options) {
        helperFunction(fn);
        helperOptions(options);
        const source = this;
        return Readable.from((async function* filtered() {
            for await (const chunk of source) {
                if (await fn(chunk)) {
                    yield chunk;
                }
            }
        })());
    },
    take(number, options) {
        const limit = helperCount(number, options);
        const source = this;
        return Readable.from((async function* taken() {
            if (limit <= 0) {
                return;
            }
            let count = 0;
            for await (const chunk of source) {
                yield chunk;
                if (++count >= limit) {
                    return;
                }
            }
        })());
    },
    drop(number, options) {
        const limit = helperCount(number, options);
        const source = this;
        return Readable.from((async function* dropped() {
            let count = 0;
            for await (const chunk of source) {
                if (count++ >= limit) {
                    yield chunk;
                }
            }
        })());
    },
    async forEach(fn, options) {
        helperFunction(fn);
        helperOptions(options);
        for await (const chunk of this) {
            await fn(chunk);
        }
    },
    async toArray(options) {
        helperOptions(options);
        const result = [];
        for await (const chunk of this) {
            result.push(chunk);
        }
        return result;
    },
    async some(fn, options) {
        helperFunction(fn);
        helperOptions(options);
        for await (const chunk of this) {
            if (await fn(chunk)) {
                return true;
            }
        }
        return false;
    },
    async every(fn, options) {
        helperFunction(fn);
        helperOptions(options);
        for await (const chunk of this) {
            if (!(await fn(chunk))) {
                return false;
            }
        }
        return true;
    },
    async find(fn, options) {
        helperFunction(fn);
        helperOptions(options);
        for await (const chunk of this) {
            if (await fn(chunk)) {
                return chunk;
            }
        }
        return undefined;
    },
    async reduce(fn, initial, options) {
        helperFunction(fn);
        helperOptions(options);
        let accumulator = initial;
        let first = arguments.length < 2;
        for await (const chunk of this) {
            if (first) {
                accumulator = chunk;
                first = false;
            } else {
                accumulator = await fn(accumulator, chunk);
            }
        }
        if (first) {
            throw streamError(TypeError, "ERR_INVALID_ARGS", "Reduce of an empty stream requires an initial value");
        }
        return accumulator;
    },
};

for (const [name, fn] of Object.entries(iteratorHelpers)) {
    Reflect.defineProperty(Readable.prototype, name, { value: fn, writable: true, configurable: true });
}
