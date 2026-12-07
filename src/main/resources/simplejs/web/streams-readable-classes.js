class ReadableStream {
    #record;

    constructor(underlyingSource = undefined, strategy = undefined) {
        if (underlyingSource === INTERNAL) {
            this.#record = strategy;
            strategy.public = this;
            return;
        }
        if (underlyingSource !== undefined && !isObject(underlyingSource)) {
            throw typeError("The underlying source must be an object");
        }
        const queuing = queuingStrategyOf(strategy);
        const source = underlyingSourceOf(underlyingSource);
        const stream = newReadableRecord();
        this.#record = stream;
        stream.public = this;
        if (source.type === "bytes") {
            if (queuing.size !== undefined) {
                throw rangeError("A byte stream cannot have a size function");
            }
            setUpByteControllerFromSource(stream, source, extractHighWaterMark(queuing, 0));
        } else {
            setUpDefaultControllerFromSource(stream, source, extractHighWaterMark(queuing, 1),
                extractSizeAlgorithm(queuing));
        }
    }

    static {
        readableRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    static from(asyncIterable) {
        return readableFrom(asyncIterable);
    }

    get locked() {
        return isReadableLocked(readableThis(this));
    }

    cancel(reason = undefined) {
        const stream = readableRecordOf(this);
        if (stream === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (isReadableLocked(stream)) {
            return rejectedWith(typeError("Cannot cancel a stream that is locked to a reader"));
        }
        return readableCancel(stream, reason);
    }

    getReader(options = undefined) {
        const stream = readableThis(this);
        const mode = memberOf(dictionaryOf(options, "options"), "mode");
        if (mode === undefined) {
            return publicDefaultReader(acquireDefaultReader(stream));
        }
        if (String(mode) !== "byob") {
            throw typeError(`'${String(mode)}' is not a valid ReadableStreamReaderMode`);
        }
        return publicByobReader(acquireByobReader(stream));
    }

    pipeThrough(transform, options = undefined) {
        const stream = readableThis(this);
        if (!isObject(transform)) {
            throw typeError("pipeThrough needs a { readable, writable } pair");
        }
        const readable = transform.readable;
        const readableRecord = readableRecordOf(readable);
        if (readableRecord === undefined) {
            throw typeError("transform.readable must be a ReadableStream");
        }
        const writable = transform.writable;
        const writableRecord = writableRecordOf(writable);
        if (writableRecord === undefined) {
            throw typeError("transform.writable must be a WritableStream");
        }
        const pipeOptions = pipeOptionsOf(options);
        if (isReadableLocked(stream)) {
            throw typeError("Cannot pipe a locked stream");
        }
        if (isWritableLocked(writableRecord)) {
            throw typeError("Cannot pipe to a locked stream");
        }
        markHandled(readablePipeTo(stream, writableRecord, pipeOptions));
        return readable;
    }

    pipeTo(destination, options = undefined) {
        const stream = readableRecordOf(this);
        if (stream === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        const destinationRecord = writableRecordOf(destination);
        if (destinationRecord === undefined) {
            return rejectedWith(typeError("pipeTo needs a WritableStream"));
        }
        let pipeOptions;
        try {
            pipeOptions = pipeOptionsOf(options);
        } catch (error) {
            return rejectedWith(error);
        }
        if (isReadableLocked(stream)) {
            return rejectedWith(typeError("Cannot pipe a locked stream"));
        }
        if (isWritableLocked(destinationRecord)) {
            return rejectedWith(typeError("Cannot pipe to a locked stream"));
        }
        return readablePipeTo(stream, destinationRecord, pipeOptions);
    }

    tee() {
        return readableTee(readableThis(this)).map(publicReadable);
    }

    values(options = undefined) {
        const stream = readableThis(this);
        const preventCancel = Boolean(memberOf(dictionaryOf(options, "options"), "preventCancel"));
        return readableAsyncIterator(stream, preventCancel);
    }
}

function readableThis(value) {
    const stream = readableRecordOf(value);
    if (stream === undefined) {
        throw typeError("Illegal invocation");
    }
    return stream;
}

class ReadableStreamDefaultReader {
    #record;

    constructor(stream) {
        if (stream === INTERNAL) {
            this.#record = arguments[1];
            this.#record.public = this;
            return;
        }
        const reader = newDefaultReaderRecord();
        this.#record = reader;
        reader.public = this;
        const streamRecord = readableRecordOf(stream);
        if (streamRecord === undefined) {
            throw typeError("ReadableStreamDefaultReader needs a ReadableStream");
        }
        setUpDefaultReader(reader, streamRecord);
    }

    static {
        defaultReaderRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get closed() {
        const reader = defaultReaderRecordOf(this);
        return reader === undefined ? rejectedWith(typeError("Illegal invocation")) : reader.closed.promise;
    }

    cancel(reason = undefined) {
        const reader = defaultReaderRecordOf(this);
        if (reader === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (reader.stream === undefined) {
            return rejectedWith(typeError("The reader has no stream"));
        }
        return readerGenericCancel(reader, reason);
    }

    read() {
        const reader = defaultReaderRecordOf(this);
        if (reader === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (reader.stream === undefined) {
            return rejectedWith(typeError("The reader has no stream"));
        }
        const request = promiseReadRequest();
        defaultReaderRead(reader, request);
        return request.promise;
    }

    releaseLock() {
        const reader = defaultReaderRecordOf(this);
        if (reader === undefined) {
            throw typeError("Illegal invocation");
        }
        if (reader.stream !== undefined) {
            defaultReaderRelease(reader);
        }
    }
}

function publicDefaultReader(reader) {
    return reader.public ?? new ReadableStreamDefaultReader(INTERNAL, reader);
}

class ReadableStreamDefaultController {
    #record;

    constructor(token = undefined, record = undefined) {
        if (token !== INTERNAL) {
            throw typeError("Illegal constructor");
        }
        this.#record = record;
        record.public = this;
    }

    static {
        defaultControllerRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get desiredSize() {
        return defaultControllerDesiredSize(defaultControllerThis(this));
    }

    close() {
        const controller = defaultControllerThis(this);
        if (!defaultControllerCanCloseOrEnqueue(controller)) {
            throw typeError("The stream is not in a state that permits close");
        }
        defaultControllerClose(controller);
    }

    enqueue(chunk = undefined) {
        const controller = defaultControllerThis(this);
        if (!defaultControllerCanCloseOrEnqueue(controller)) {
            throw typeError("The stream is not in a state that permits enqueue");
        }
        defaultControllerEnqueue(controller, chunk);
    }

    error(error = undefined) {
        defaultControllerError(defaultControllerThis(this), error);
    }
}

function defaultControllerThis(value) {
    const controller = defaultControllerRecordOf(value);
    if (controller === undefined) {
        throw typeError("Illegal invocation");
    }
    return controller;
}
