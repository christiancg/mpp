let readableRecordOf;
let defaultReaderRecordOf;
let defaultControllerRecordOf;

function underlyingSourceOf(value) {
    if (value === undefined) {
        return { source: null };
    }
    if (!isObject(value)) {
        throw typeError("The underlying source must be an object");
    }
    const autoAllocate = value.autoAllocateChunkSize;
    const result = {
        source: value,
        autoAllocateChunkSize: autoAllocate === undefined ? undefined
            : enforceRangeUnsigned(autoAllocate, "autoAllocateChunkSize"),
        cancel: callbackOf(value.cancel, "cancel"),
        pull: callbackOf(value.pull, "pull"),
        start: callbackOf(value.start, "start"),
    };
    const type = value.type;
    if (type !== undefined) {
        const text = String(type);
        if (text !== "bytes") {
            throw typeError(`'${text}' is not a valid ReadableStreamType`);
        }
        result.type = text;
    }
    return result;
}

function queuingStrategyOf(value) {
    if (value !== undefined && value !== null && !isObject(value)) {
        throw typeError("The queuing strategy must be an object");
    }
    const highWaterMark = memberOf(value, "highWaterMark");
    const size = memberOf(value, "size");
    const strategy = {};
    if (highWaterMark !== undefined) {
        strategy.highWaterMark = unrestrictedDouble(highWaterMark);
    }
    if (size !== undefined) {
        strategy.size = callbackOf(size, "size");
    }
    return strategy;
}

function newReadableRecord() {
    return { state: "readable", reader: undefined, storedError: undefined, disturbed: false, controller: undefined };
}

function createReadableStream(start, pull, cancel, highWaterMark = 1, size = () => 1) {
    const stream = newReadableRecord();
    const controller = newDefaultControllerRecord();
    setUpDefaultController(stream, controller, start, pull, cancel, highWaterMark, size);
    return stream;
}

function publicReadable(stream) {
    return stream.public ?? new ReadableStream(INTERNAL, stream);
}

function isReadableLocked(stream) {
    return stream.reader !== undefined;
}

function readableCancel(stream, reason) {
    stream.disturbed = true;
    if (stream.state === "closed") {
        return resolvedWith(undefined);
    }
    if (stream.state === "errored") {
        return rejectedWith(stream.storedError);
    }
    readableClose(stream);
    const reader = stream.reader;
    if (reader !== undefined && reader.kind === "byob") {
        const requests = reader.readIntoRequests;
        reader.readIntoRequests = [];
        for (const request of requests) {
            request.closeSteps(undefined);
        }
    }
    return transformPromise(stream.controller.cancelSteps(reason), () => undefined);
}

function readableClose(stream) {
    stream.state = "closed";
    const reader = stream.reader;
    if (reader === undefined) {
        return;
    }
    reader.closed.resolve(undefined);
    if (reader.kind === "default") {
        const requests = reader.readRequests;
        reader.readRequests = [];
        for (const request of requests) {
            request.closeSteps();
        }
    }
}

function readableError(stream, error) {
    stream.state = "errored";
    stream.storedError = error;
    const reader = stream.reader;
    if (reader === undefined) {
        return;
    }
    reader.closed.reject(error);
    markHandled(reader.closed.promise);
    if (reader.kind === "default") {
        defaultReaderErrorReadRequests(reader, error);
    } else {
        byobReaderErrorReadIntoRequests(reader, error);
    }
}

function readableAddReadRequest(stream, request) {
    stream.reader.readRequests.push(request);
}

function readableFulfillReadRequest(stream, chunk, done) {
    const request = stream.reader.readRequests.shift();
    if (done) {
        request.closeSteps();
    } else {
        request.chunkSteps(chunk);
    }
}

function readableNumReadRequests(stream) {
    return stream.reader.readRequests.length;
}

function readableHasDefaultReader(stream) {
    return stream.reader !== undefined && stream.reader.kind === "default";
}

function readerGenericInitialize(reader, stream) {
    reader.stream = stream;
    stream.reader = reader;
    if (stream.state === "readable") {
        reader.closed = newPromise();
    } else if (stream.state === "closed") {
        reader.closed = newPromise();
        reader.closed.resolve(undefined);
    } else {
        reader.closed = newPromise();
        reader.closed.reject(stream.storedError);
        markHandled(reader.closed.promise);
    }
}

function readerGenericCancel(reader, reason) {
    return readableCancel(reader.stream, reason);
}

function readerGenericRelease(reader) {
    const stream = reader.stream;
    const error = typeError("The reader's lock was released");
    if (stream.state === "readable") {
        reader.closed.reject(error);
    } else {
        reader.closed = newPromise();
        reader.closed.reject(error);
    }
    markHandled(reader.closed.promise);
    stream.controller.releaseSteps();
    stream.reader = undefined;
    reader.stream = undefined;
}

function newDefaultReaderRecord() {
    return { kind: "default", stream: undefined, closed: undefined, readRequests: [] };
}

function acquireDefaultReader(stream) {
    const reader = newDefaultReaderRecord();
    setUpDefaultReader(reader, stream);
    return reader;
}

function setUpDefaultReader(reader, stream) {
    if (isReadableLocked(stream)) {
        throw typeError("The stream is already locked to a reader");
    }
    readerGenericInitialize(reader, stream);
    reader.readRequests = [];
}

function defaultReaderRead(reader, request) {
    const stream = reader.stream;
    stream.disturbed = true;
    if (stream.state === "closed") {
        request.closeSteps();
    } else if (stream.state === "errored") {
        request.errorSteps(stream.storedError);
    } else {
        stream.controller.pullSteps(request);
    }
}

function defaultReaderRelease(reader) {
    readerGenericRelease(reader);
    defaultReaderErrorReadRequests(reader, typeError("The reader's lock was released"));
}

function defaultReaderErrorReadRequests(reader, error) {
    const requests = reader.readRequests;
    reader.readRequests = [];
    for (const request of requests) {
        request.errorSteps(error);
    }
}

function promiseReadRequest() {
    const result = newPromise();
    return {
        promise: result.promise,
        chunkSteps: (chunk) => result.resolve({ value: chunk, done: false }),
        closeSteps: () => result.resolve({ value: undefined, done: true }),
        errorSteps: (error) => result.reject(error),
    };
}

function newDefaultControllerRecord() {
    return {
        kind: "default", stream: undefined, queue: [], queueTotalSize: 0, started: false, closeRequested: false,
        pullAgain: false, pulling: false, strategySize: undefined, strategyHWM: 0, pullAlgorithm: undefined,
        cancelAlgorithm: undefined, cancelSteps: undefined, pullSteps: undefined, releaseSteps: undefined,
    };
}

function setUpDefaultController(stream, controller, start, pull, cancel, highWaterMark, size) {
    controller.stream = stream;
    resetQueue(controller);
    controller.started = false;
    controller.closeRequested = false;
    controller.pullAgain = false;
    controller.pulling = false;
    controller.strategySize = size;
    controller.strategyHWM = highWaterMark;
    controller.pullAlgorithm = pull;
    controller.cancelAlgorithm = cancel;
    controller.cancelSteps = (reason) => {
        resetQueue(controller);
        const result = controller.cancelAlgorithm(reason);
        defaultControllerClearAlgorithms(controller);
        return result;
    };
    controller.pullSteps = (request) => defaultControllerPullSteps(controller, request);
    controller.releaseSteps = () => undefined;
    stream.controller = controller;
    const startResult = start(publicDefaultController(controller));
    uponPromise(resolvedWith(startResult), () => {
        controller.started = true;
        defaultControllerCallPullIfNeeded(controller);
    }, (error) => defaultControllerError(controller, error));
}

function uponPromise(promise, onFulfilled, onRejected) {
    markHandled(upon(promise, onFulfilled, onRejected));
}

function setUpDefaultControllerFromSource(stream, source, highWaterMark, size) {
    const controller = newDefaultControllerRecord();
    const thisValue = source.source;
    const start = source.start === undefined ? () => undefined
        : (publicController) => Reflect.apply(source.start, thisValue, [publicController]);
    const pull = source.pull === undefined ? () => resolvedWith(undefined)
        : () => promiseCall(source.pull, thisValue, [publicDefaultController(controller)]);
    const cancel = source.cancel === undefined ? () => resolvedWith(undefined)
        : (reason) => promiseCall(source.cancel, thisValue, [reason]);
    setUpDefaultController(stream, controller, start, pull, cancel, highWaterMark, size);
}

function publicDefaultController(controller) {
    return controller.public ?? new ReadableStreamDefaultController(INTERNAL, controller);
}

function defaultControllerPullSteps(controller, request) {
    const stream = controller.stream;
    if (controller.queue.length > 0) {
        const chunk = dequeueValue(controller);
        if (controller.closeRequested && controller.queue.length === 0) {
            defaultControllerClearAlgorithms(controller);
            readableClose(stream);
        } else {
            defaultControllerCallPullIfNeeded(controller);
        }
        request.chunkSteps(chunk);
    } else {
        readableAddReadRequest(stream, request);
        defaultControllerCallPullIfNeeded(controller);
    }
}

function defaultControllerCallPullIfNeeded(controller) {
    if (!defaultControllerShouldCallPull(controller)) {
        return;
    }
    if (controller.pulling) {
        controller.pullAgain = true;
        return;
    }
    controller.pulling = true;
    uponPromise(controller.pullAlgorithm(), () => {
        controller.pulling = false;
        if (controller.pullAgain) {
            controller.pullAgain = false;
            defaultControllerCallPullIfNeeded(controller);
        }
    }, (error) => defaultControllerError(controller, error));
}

function defaultControllerShouldCallPull(controller) {
    const stream = controller.stream;
    if (!defaultControllerCanCloseOrEnqueue(controller) || !controller.started) {
        return false;
    }
    if (isReadableLocked(stream) && readableHasDefaultReader(stream) && readableNumReadRequests(stream) > 0) {
        return true;
    }
    return defaultControllerDesiredSize(controller) > 0;
}

function defaultControllerClearAlgorithms(controller) {
    controller.pullAlgorithm = undefined;
    controller.cancelAlgorithm = undefined;
    controller.strategySize = undefined;
}

function defaultControllerClose(controller) {
    if (!defaultControllerCanCloseOrEnqueue(controller)) {
        return;
    }
    controller.closeRequested = true;
    if (controller.queue.length === 0) {
        defaultControllerClearAlgorithms(controller);
        readableClose(controller.stream);
    }
}

function defaultControllerEnqueue(controller, chunk) {
    if (!defaultControllerCanCloseOrEnqueue(controller)) {
        return;
    }
    const stream = controller.stream;
    if (isReadableLocked(stream) && readableHasDefaultReader(stream) && readableNumReadRequests(stream) > 0) {
        readableFulfillReadRequest(stream, chunk, false);
    } else {
        let size;
        try {
            size = controller.strategySize(chunk);
        } catch (error) {
            defaultControllerError(controller, error);
            throw error;
        }
        try {
            enqueueValueWithSize(controller, chunk, size);
        } catch (error) {
            defaultControllerError(controller, error);
            throw error;
        }
    }
    defaultControllerCallPullIfNeeded(controller);
}

function defaultControllerError(controller, error) {
    const stream = controller.stream;
    if (stream.state !== "readable") {
        return;
    }
    resetQueue(controller);
    defaultControllerClearAlgorithms(controller);
    readableError(stream, error);
}

function defaultControllerDesiredSize(controller) {
    const state = controller.stream.state;
    if (state === "errored") {
        return null;
    }
    if (state === "closed") {
        return 0;
    }
    return controller.strategyHWM - controller.queueTotalSize;
}

function defaultControllerHasBackpressure(controller) {
    return !defaultControllerShouldCallPull(controller);
}

function defaultControllerCanCloseOrEnqueue(controller) {
    return !controller.closeRequested && controller.stream.state === "readable";
}
