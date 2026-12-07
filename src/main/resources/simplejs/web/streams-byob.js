function byteControllerRespond(controller, bytesWritten) {
    const first = controller.pendingPullIntos[0];
    if (controller.stream.state === "closed") {
        if (bytesWritten !== 0) {
            throw typeError("bytesWritten must be 0 when calling respond() on a closed stream");
        }
    } else {
        if (bytesWritten === 0) {
            throw typeError("bytesWritten must be greater than 0 when calling respond() on a readable stream");
        }
        if (first.bytesFilled + bytesWritten > first.byteLength) {
            throw rangeError("bytesWritten out of range");
        }
    }
    first.buffer = transferArrayBuffer(first.buffer);
    byteControllerRespondInternal(controller, bytesWritten);
}

function byteControllerRespondInClosedState(controller, first) {
    if (first.readerType === "none") {
        byteControllerShiftPendingPullInto(controller);
    }
    const stream = controller.stream;
    if (readableHasByobReader(stream)) {
        const filled = [];
        while (filled.length < readableNumReadIntoRequests(stream)) {
            filled.push(byteControllerShiftPendingPullInto(controller));
        }
        for (const descriptor of filled) {
            byteControllerCommitPullIntoDescriptor(stream, descriptor);
        }
    }
}

function byteControllerRespondInReadableState(controller, bytesWritten, descriptor) {
    byteControllerFillHeadPullIntoDescriptor(controller, bytesWritten, descriptor);
    if (descriptor.readerType === "none") {
        byteControllerEnqueueDetachedPullIntoToQueue(controller, descriptor);
        for (const filled of byteControllerProcessPullIntoDescriptorsUsingQueue(controller)) {
            byteControllerCommitPullIntoDescriptor(controller.stream, filled);
        }
        return;
    }
    if (descriptor.bytesFilled < descriptor.minimumFill) {
        return;
    }
    byteControllerShiftPendingPullInto(controller);
    const remainder = descriptor.bytesFilled % descriptor.elementSize;
    if (remainder > 0) {
        const end = descriptor.byteOffset + descriptor.bytesFilled;
        byteControllerEnqueueClonedChunkToQueue(controller, descriptor.buffer, end - remainder, remainder);
    }
    descriptor.bytesFilled -= remainder;
    const filledDescriptors = byteControllerProcessPullIntoDescriptorsUsingQueue(controller);
    byteControllerCommitPullIntoDescriptor(controller.stream, descriptor);
    for (const filled of filledDescriptors) {
        byteControllerCommitPullIntoDescriptor(controller.stream, filled);
    }
}

function byteControllerRespondInternal(controller, bytesWritten) {
    const first = controller.pendingPullIntos[0];
    byteControllerInvalidateByobRequest(controller);
    if (controller.stream.state === "closed") {
        byteControllerRespondInClosedState(controller, first);
    } else {
        byteControllerRespondInReadableState(controller, bytesWritten, first);
    }
    byteControllerCallPullIfNeeded(controller);
}

function byteControllerRespondWithNewView(controller, view) {
    const first = controller.pendingPullIntos[0];
    if (controller.stream.state === "closed") {
        if (view.byteLength !== 0) {
            throw typeError("The view's length must be 0 when calling respondWithNewView() on a closed stream");
        }
    } else if (view.byteLength === 0) {
        throw typeError("The view's length must be greater than 0 on a readable stream");
    }
    if (first.byteOffset + first.bytesFilled !== view.byteOffset) {
        throw rangeError("The region specified by view does not match byobRequest");
    }
    if (first.bufferByteLength !== view.buffer.byteLength) {
        throw rangeError("The buffer of view has different capacity than byobRequest");
    }
    if (first.bytesFilled + view.byteLength > first.byteLength) {
        throw rangeError("The region specified by view is larger than byobRequest");
    }
    const viewByteLength = view.byteLength;
    first.buffer = transferArrayBuffer(view.buffer);
    byteControllerRespondInternal(controller, viewByteLength);
}

function byteControllerShiftPendingPullInto(controller) {
    return controller.pendingPullIntos.shift();
}

function newByobReaderRecord() {
    return { kind: "byob", stream: undefined, closed: undefined, readIntoRequests: [] };
}

function acquireByobReader(stream) {
    const reader = newByobReaderRecord();
    setUpByobReader(reader, stream);
    return reader;
}

function setUpByobReader(reader, stream) {
    if (isReadableLocked(stream)) {
        throw typeError("The stream is already locked to a reader");
    }
    if (stream.controller.kind !== "bytes") {
        throw typeError("A BYOB reader needs a readable byte stream");
    }
    readerGenericInitialize(reader, stream);
    reader.readIntoRequests = [];
}

function byobReaderRead(reader, view, min, request) {
    const stream = reader.stream;
    stream.disturbed = true;
    if (stream.state === "errored") {
        request.errorSteps(stream.storedError);
    } else {
        byteControllerPullInto(stream.controller, view, min, request);
    }
}

function byobReaderRelease(reader) {
    readerGenericRelease(reader);
    byobReaderErrorReadIntoRequests(reader, typeError("The reader's lock was released"));
}

function byobReaderErrorReadIntoRequests(reader, error) {
    const requests = reader.readIntoRequests;
    reader.readIntoRequests = [];
    for (const request of requests) {
        request.errorSteps(error);
    }
}

function publicByobReader(reader) {
    return reader.public ?? new ReadableStreamBYOBReader(INTERNAL, reader);
}

class ReadableStreamBYOBReader {
    #record;

    constructor(stream) {
        if (stream === INTERNAL) {
            this.#record = arguments[1];
            this.#record.public = this;
            return;
        }
        const reader = newByobReaderRecord();
        this.#record = reader;
        reader.public = this;
        const streamRecord = readableRecordOf(stream);
        if (streamRecord === undefined) {
            throw typeError("ReadableStreamBYOBReader needs a ReadableStream");
        }
        setUpByobReader(reader, streamRecord);
    }

    static {
        byobReaderRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get closed() {
        const reader = byobReaderRecordOf(this);
        return reader === undefined ? rejectedWith(typeError("Illegal invocation")) : reader.closed.promise;
    }

    cancel(reason = undefined) {
        const reader = byobReaderRecordOf(this);
        if (reader === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        if (reader.stream === undefined) {
            return rejectedWith(typeError("The reader has no stream"));
        }
        return readerGenericCancel(reader, reason);
    }

    read(view, options = undefined) {
        const reader = byobReaderRecordOf(this);
        if (reader === undefined) {
            return rejectedWith(typeError("Illegal invocation"));
        }
        let min;
        try {
            arrayBufferViewOf(view, "view");
            const given = memberOf(dictionaryOf(options, "options"), "min");
            min = given === undefined ? 1 : enforceRangeUnsigned(given, "min");
        } catch (error) {
            return rejectedWith(error);
        }
        if (view.byteLength === 0) {
            return rejectedWith(typeError("view must have non-zero byteLength"));
        }
        if (view.buffer.byteLength === 0) {
            return rejectedWith(typeError("view's buffer must have non-zero byteLength"));
        }
        if (isDetached(view.buffer)) {
            return rejectedWith(typeError("view's buffer has been detached"));
        }
        if (min === 0) {
            return rejectedWith(typeError("min must be greater than 0"));
        }
        const limit = typedArrayName(view) === undefined ? view.byteLength : view.length;
        if (min > limit) {
            return rejectedWith(rangeError("min is greater than the view's length"));
        }
        if (reader.stream === undefined) {
            return rejectedWith(typeError("The reader has no stream"));
        }
        const result = newPromise();
        byobReaderRead(reader, view, min, {
            chunkSteps: (chunk) => result.resolve({ value: chunk, done: false }),
            closeSteps: (chunk) => result.resolve({ value: chunk, done: true }),
            errorSteps: (error) => result.reject(error),
        });
        return result.promise;
    }

    releaseLock() {
        const reader = byobReaderRecordOf(this);
        if (reader === undefined) {
            throw typeError("Illegal invocation");
        }
        if (reader.stream !== undefined) {
            byobReaderRelease(reader);
        }
    }
}

class ReadableByteStreamController {
    #record;

    constructor(token = undefined, record = undefined) {
        if (token !== INTERNAL) {
            throw typeError("Illegal constructor");
        }
        this.#record = record;
        record.public = this;
    }

    static {
        byteControllerRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get byobRequest() {
        return byteControllerGetByobRequest(byteControllerThis(this));
    }

    get desiredSize() {
        return byteControllerDesiredSize(byteControllerThis(this));
    }

    close() {
        const controller = byteControllerThis(this);
        if (controller.closeRequested) {
            throw typeError("The stream has already been closed");
        }
        if (controller.stream.state !== "readable") {
            throw typeError("The stream is not in a state that permits close");
        }
        byteControllerClose(controller);
    }

    enqueue(chunk) {
        const controller = byteControllerThis(this);
        arrayBufferViewOf(chunk, "chunk");
        if (chunk.byteLength === 0) {
            throw typeError("chunk must have non-zero byteLength");
        }
        if (chunk.buffer.byteLength === 0) {
            throw typeError("chunk's buffer must have non-zero byteLength");
        }
        if (controller.closeRequested) {
            throw typeError("The stream has already been closed");
        }
        if (controller.stream.state !== "readable") {
            throw typeError("The stream is not in a state that permits enqueue");
        }
        byteControllerEnqueue(controller, chunk);
    }

    error(error = undefined) {
        byteControllerError(byteControllerThis(this), error);
    }
}

function byteControllerThis(value) {
    const controller = byteControllerRecordOf(value);
    if (controller === undefined) {
        throw typeError("Illegal invocation");
    }
    return controller;
}

class ReadableStreamBYOBRequest {
    #record;

    constructor(token = undefined, record = undefined) {
        if (token !== INTERNAL) {
            throw typeError("Illegal constructor");
        }
        this.#record = record;
    }

    static {
        byobRequestRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get view() {
        return byobRequestThis(this).view;
    }

    respond(bytesWritten) {
        const request = byobRequestThis(this);
        const written = enforceRangeUnsigned(bytesWritten, "bytesWritten");
        if (request.controller === undefined) {
            throw typeError("This BYOB request has been invalidated");
        }
        if (isDetached(request.view.buffer)) {
            throw typeError("The BYOB request's buffer has been detached");
        }
        byteControllerRespond(request.controller, written);
    }

    respondWithNewView(view) {
        const request = byobRequestThis(this);
        arrayBufferViewOf(view, "view");
        if (request.controller === undefined) {
            throw typeError("This BYOB request has been invalidated");
        }
        if (isDetached(view.buffer)) {
            throw typeError("The given view's buffer has been detached");
        }
        byteControllerRespondWithNewView(request.controller, view);
    }
}

function byobRequestThis(value) {
    const request = byobRequestRecordOf(value);
    if (request === undefined) {
        throw typeError("Illegal invocation");
    }
    return request;
}
