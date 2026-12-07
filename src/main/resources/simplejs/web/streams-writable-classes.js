class WritableStream {
    #record;

    constructor(underlyingSink = undefined, strategy = undefined) {
        if (underlyingSink === INTERNAL) {
            this.#record = strategy;
            strategy.public = this;
            return;
        }
        if (underlyingSink !== undefined && !isObject(underlyingSink)) {
            throw typeError("The underlying sink must be an object");
        }
        const queuing = queuingStrategyOf(strategy);
        const sink = underlyingSinkOf(underlyingSink);
        const stream = newWritableRecord();
        this.#record = stream;
        stream.public = this;
        setUpWritableControllerFromSink(stream, sink, extractHighWaterMark(queuing, 1),
            extractSizeAlgorithm(queuing));
    }

    static {
        writableRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get locked() {
        return isWritableLocked(writableThis(this));
    }

    abort(reason = undefined) {
        const stream = writableRecordOf(this);
        if (stream === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (isWritableLocked(stream)) {
            return rejectedWith(typeError("Cannot abort a stream that is locked to a writer"));
        }
        return writableAbort(stream, reason);
    }

    close() {
        const stream = writableRecordOf(this);
        if (stream === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (isWritableLocked(stream)) {
            return rejectedWith(typeError("Cannot close a stream that is locked to a writer"));
        }
        if (writableCloseQueuedOrInFlight(stream)) {
            return rejectedWith(typeError("Cannot close a stream that is already closing"));
        }
        return writableClose(stream);
    }

    getWriter() {
        return publicWriter(acquireDefaultWriter(writableThis(this)));
    }
}

function writableThis(value) {
    const stream = writableRecordOf(value);
    if (stream === undefined) {
        throw typeError("Illegal invocation");
    }
    return stream;
}

function publicWriter(writer) {
    return writer.public ?? new WritableStreamDefaultWriter(INTERNAL, writer);
}

class WritableStreamDefaultWriter {
    #record;

    constructor(stream) {
        if (stream === INTERNAL) {
            this.#record = arguments[1];
            this.#record.public = this;
            return;
        }
        const writer = newWriterRecord();
        this.#record = writer;
        writer.public = this;
        const streamRecord = writableRecordOf(stream);
        if (streamRecord === undefined) {
            throw typeError("WritableStreamDefaultWriter needs a WritableStream");
        }
        setUpDefaultWriter(writer, streamRecord);
    }

    static {
        writerRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get closed() {
        const writer = writerRecordOf(this);
        return writer === undefined ? rejectedWith(typeError("Illegal invocation")) : writer.closed.promise;
    }

    get desiredSize() {
        const writer = writerRecordOf(this);
        if (writer === undefined) {
            throw typeError("Illegal invocation");
        }
        if (writer.stream === undefined) {
            throw typeError("The writer has no stream");
        }
        return writerDesiredSize(writer);
    }

    get ready() {
        const writer = writerRecordOf(this);
        return writer === undefined ? rejectedWith(typeError("Illegal invocation")) : writer.ready.promise;
    }

    abort(reason = undefined) {
        const writer = writerRecordOf(this);
        if (writer === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (writer.stream === undefined) {
            return rejectedWith(typeError("The writer has no stream"));
        }
        return writableAbort(writer.stream, reason);
    }

    close() {
        const writer = writerRecordOf(this);
        if (writer === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        const stream = writer.stream;
        if (stream === undefined) {
            return rejectedWith(typeError("The writer has no stream"));
        }
        if (writableCloseQueuedOrInFlight(stream)) {
            return rejectedWith(typeError("Cannot close a stream that is already closing"));
        }
        return writableClose(stream);
    }

    releaseLock() {
        const writer = writerRecordOf(this);
        if (writer === undefined) {
            throw typeError("Illegal invocation");
        }
        if (writer.stream !== undefined) {
            writableDefaultWriterRelease(writer);
        }
    }

    write(chunk = undefined) {
        const writer = writerRecordOf(this);
        if (writer === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (writer.stream === undefined) {
            return rejectedWith(typeError("The writer has no stream"));
        }
        return writableDefaultWriterWrite(writer, chunk);
    }
}

class WritableStreamDefaultController {
    #record;

    constructor(token = undefined, record = undefined) {
        if (token !== INTERNAL) {
            throw typeError("Illegal constructor");
        }
        this.#record = record;
        record.public = this;
    }

    static {
        writableControllerRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get signal() {
        return writableControllerThis(this).abortController.signal;
    }

    error(error = undefined) {
        const controller = writableControllerThis(this);
        if (controller.stream.state !== "writable") {
            return;
        }
        writableControllerError(controller, error);
    }
}

function writableControllerThis(value) {
    const controller = writableControllerRecordOf(value);
    if (controller === undefined) {
        throw typeError("Illegal invocation");
    }
    return controller;
}
