let writableRecordOf;
let writerRecordOf;
let writableControllerRecordOf;

const CLOSE_SENTINEL = Symbol("close sentinel");

function underlyingSinkOf(value) {
    if (value === undefined) {
        return { sink: null };
    }
    if (!isObject(value)) {
        throw typeError("The underlying sink must be an object");
    }
    const sink = {
        sink: value,
        abort: callbackOf(value.abort, "abort"),
        close: callbackOf(value.close, "close"),
        start: callbackOf(value.start, "start"),
    };
    if (value.type !== undefined) {
        throw rangeError("Invalid type is specified");
    }
    sink.write = callbackOf(value.write, "write");
    return sink;
}

function newWritableRecord() {
    return {
        state: "writable", storedError: undefined, writer: undefined, controller: undefined,
        inFlightWriteRequest: undefined, closeRequest: undefined, inFlightCloseRequest: undefined,
        pendingAbortRequest: undefined, writeRequests: [], backpressure: false,
    };
}

function createWritableStream(start, write, close, abort, highWaterMark = 1, size = () => 1) {
    const stream = newWritableRecord();
    setUpWritableController(stream, newWritableControllerRecord(), start, write, close, abort, highWaterMark, size);
    return stream;
}

function publicWritable(stream) {
    return stream.public ?? new WritableStream(INTERNAL, stream);
}

function isWritableLocked(stream) {
    return stream.writer !== undefined;
}

function writableAbort(stream, reason) {
    if (stream.state === "closed" || stream.state === "errored") {
        return resolvedWith(undefined);
    }
    stream.controller.abortController.abort(reason);
    const state = stream.state;
    if (state === "closed" || state === "errored") {
        return resolvedWith(undefined);
    }
    if (stream.pendingAbortRequest !== undefined) {
        return stream.pendingAbortRequest.tracked.promise;
    }
    let wasAlreadyErroring = false;
    let abortReason = reason;
    if (state === "erroring") {
        wasAlreadyErroring = true;
        abortReason = undefined;
    }
    const tracked = trackedPromise();
    stream.pendingAbortRequest = { tracked, reason: abortReason, wasAlreadyErroring };
    if (!wasAlreadyErroring) {
        writableStartErroring(stream, abortReason);
    }
    return tracked.promise;
}

function writableClose(stream) {
    const state = stream.state;
    if (state === "closed" || state === "errored") {
        return rejectedWith(typeError("The stream is not in the writable state and cannot be closed"));
    }
    const tracked = trackedPromise();
    stream.closeRequest = tracked;
    const writer = stream.writer;
    if (writer !== undefined && stream.backpressure && state === "writable") {
        writer.ready.resolve(undefined);
    }
    writableControllerClose(stream.controller);
    return tracked.promise;
}

function writableAddWriteRequest(stream) {
    const tracked = trackedPromise();
    stream.writeRequests.push(tracked);
    return tracked.promise;
}

function writableDealWithRejection(stream, error) {
    if (stream.state === "writable") {
        writableStartErroring(stream, error);
        return;
    }
    writableFinishErroring(stream);
}

function writableFinishErroring(stream) {
    stream.state = "errored";
    stream.controller.errorSteps();
    const storedError = stream.storedError;
    for (const request of stream.writeRequests) {
        request.reject(storedError);
    }
    stream.writeRequests = [];
    const abortRequest = stream.pendingAbortRequest;
    if (abortRequest === undefined) {
        writableRejectCloseAndClosedPromiseIfNeeded(stream);
        return;
    }
    stream.pendingAbortRequest = undefined;
    if (abortRequest.wasAlreadyErroring) {
        abortRequest.tracked.reject(storedError);
        writableRejectCloseAndClosedPromiseIfNeeded(stream);
        return;
    }
    uponPromise(stream.controller.abortSteps(abortRequest.reason), () => {
        abortRequest.tracked.resolve(undefined);
        writableRejectCloseAndClosedPromiseIfNeeded(stream);
    }, (reason) => {
        abortRequest.tracked.reject(reason);
        writableRejectCloseAndClosedPromiseIfNeeded(stream);
    });
}

function writableFinishInFlightClose(stream) {
    stream.inFlightCloseRequest.resolve(undefined);
    stream.inFlightCloseRequest = undefined;
    if (stream.state === "erroring") {
        stream.storedError = undefined;
        if (stream.pendingAbortRequest !== undefined) {
            stream.pendingAbortRequest.tracked.resolve(undefined);
            stream.pendingAbortRequest = undefined;
        }
    }
    stream.state = "closed";
    if (stream.writer !== undefined) {
        stream.writer.closed.resolve(undefined);
    }
}

function writableFinishInFlightCloseWithError(stream, error) {
    stream.inFlightCloseRequest.reject(error);
    stream.inFlightCloseRequest = undefined;
    if (stream.pendingAbortRequest !== undefined) {
        stream.pendingAbortRequest.tracked.reject(error);
        stream.pendingAbortRequest = undefined;
    }
    writableDealWithRejection(stream, error);
}

function writableFinishInFlightWrite(stream) {
    stream.inFlightWriteRequest.resolve(undefined);
    stream.inFlightWriteRequest = undefined;
}

function writableFinishInFlightWriteWithError(stream, error) {
    stream.inFlightWriteRequest.reject(error);
    stream.inFlightWriteRequest = undefined;
    writableDealWithRejection(stream, error);
}

function writableCloseQueuedOrInFlight(stream) {
    return stream.closeRequest !== undefined || stream.inFlightCloseRequest !== undefined;
}

function writableHasOperationMarkedInFlight(stream) {
    return stream.inFlightWriteRequest !== undefined || stream.inFlightCloseRequest !== undefined;
}

function writableRejectCloseAndClosedPromiseIfNeeded(stream) {
    if (stream.closeRequest !== undefined) {
        stream.closeRequest.reject(stream.storedError);
        stream.closeRequest = undefined;
    }
    const writer = stream.writer;
    if (writer !== undefined) {
        writer.closed.reject(stream.storedError);
        markHandled(writer.closed.promise);
    }
}

function writableStartErroring(stream, reason) {
    const controller = stream.controller;
    stream.state = "erroring";
    stream.storedError = reason;
    if (stream.writer !== undefined) {
        writerEnsureReadyPromiseRejected(stream.writer, reason);
    }
    if (!writableHasOperationMarkedInFlight(stream) && controller.started) {
        writableFinishErroring(stream);
    }
}

function writableUpdateBackpressure(stream, backpressure) {
    const writer = stream.writer;
    if (writer !== undefined && backpressure !== stream.backpressure) {
        if (backpressure) {
            writer.ready = trackedPromise();
        } else {
            writer.ready.resolve(undefined);
        }
    }
    stream.backpressure = backpressure;
}

function newWriterRecord() {
    return { stream: undefined, closed: undefined, ready: undefined };
}

function acquireDefaultWriter(stream) {
    const writer = newWriterRecord();
    setUpDefaultWriter(writer, stream);
    return writer;
}

function setUpDefaultWriter(writer, stream) {
    if (isWritableLocked(stream)) {
        throw typeError("The stream is already locked to a writer");
    }
    writer.stream = stream;
    stream.writer = writer;
    const state = stream.state;
    if (state === "writable") {
        writer.ready = !writableCloseQueuedOrInFlight(stream) && stream.backpressure ? trackedPromise()
            : resolvedTracked(undefined);
        writer.closed = trackedPromise();
    } else if (state === "erroring") {
        writer.ready = rejectedTracked(stream.storedError);
        writer.closed = trackedPromise();
    } else if (state === "closed") {
        writer.ready = resolvedTracked(undefined);
        writer.closed = resolvedTracked(undefined);
    } else {
        writer.ready = rejectedTracked(stream.storedError);
        writer.closed = rejectedTracked(stream.storedError);
    }
}

function writableDefaultWriterCloseWithErrorPropagation(writer) {
    const stream = writer.stream;
    const state = stream.state;
    if (writableCloseQueuedOrInFlight(stream) || state === "closed") {
        return resolvedWith(undefined);
    }
    if (state === "errored") {
        return rejectedWith(stream.storedError);
    }
    return writableClose(stream);
}

function writerEnsureClosedPromiseRejected(writer, error) {
    if (writer.closed.pending) {
        writer.closed.reject(error);
    } else {
        writer.closed = rejectedTracked(error);
    }
    markHandled(writer.closed.promise);
}

function writerEnsureReadyPromiseRejected(writer, error) {
    if (writer.ready.pending) {
        writer.ready.reject(error);
    } else {
        writer.ready = rejectedTracked(error);
    }
    markHandled(writer.ready.promise);
}

function writerDesiredSize(writer) {
    const state = writer.stream.state;
    if (state === "errored" || state === "erroring") {
        return null;
    }
    if (state === "closed") {
        return 0;
    }
    return writableControllerDesiredSize(writer.stream.controller);
}

function writableDefaultWriterRelease(writer) {
    const released = typeError("The writer's lock was released");
    writerEnsureReadyPromiseRejected(writer, released);
    writerEnsureClosedPromiseRejected(writer, released);
    writer.stream.writer = undefined;
    writer.stream = undefined;
}

function writableDefaultWriterWrite(writer, chunk) {
    const stream = writer.stream;
    const controller = stream.controller;
    const chunkSize = writableControllerChunkSize(controller, chunk);
    if (stream !== writer.stream) {
        return rejectedWith(typeError("The writer's lock was released"));
    }
    const state = stream.state;
    if (state === "errored") {
        return rejectedWith(stream.storedError);
    }
    if (writableCloseQueuedOrInFlight(stream) || state === "closed") {
        return rejectedWith(typeError("The stream is closing or closed and cannot be written to"));
    }
    if (state === "erroring") {
        return rejectedWith(stream.storedError);
    }
    const promise = writableAddWriteRequest(stream);
    writableControllerWrite(controller, chunk, chunkSize);
    return promise;
}

function newWritableControllerRecord() {
    return {
        stream: undefined, abortController: undefined, queue: [], queueTotalSize: 0, started: false,
        strategyHWM: 0, strategySize: undefined, writeAlgorithm: undefined, closeAlgorithm: undefined,
        abortAlgorithm: undefined, abortSteps: undefined, errorSteps: undefined,
    };
}

function setUpWritableController(stream, controller, start, write, close, abort, highWaterMark, size) {
    controller.stream = stream;
    stream.controller = controller;
    resetQueue(controller);
    controller.abortController = new AbortController();
    controller.started = false;
    controller.strategySize = size;
    controller.strategyHWM = highWaterMark;
    controller.writeAlgorithm = write;
    controller.closeAlgorithm = close;
    controller.abortAlgorithm = abort;
    controller.abortSteps = (reason) => {
        const result = controller.abortAlgorithm(reason);
        writableControllerClearAlgorithms(controller);
        return result;
    };
    controller.errorSteps = () => resetQueue(controller);
    writableUpdateBackpressure(stream, writableControllerDesiredSize(controller) <= 0);
    const startResult = start(publicWritableController(controller));
    uponPromise(resolvedWith(startResult), () => {
        controller.started = true;
        writableControllerAdvanceQueueIfNeeded(controller);
    }, (reason) => {
        controller.started = true;
        writableDealWithRejection(stream, reason);
    });
}

function setUpWritableControllerFromSink(stream, sink, highWaterMark, size) {
    const controller = newWritableControllerRecord();
    const thisValue = sink.sink;
    const start = sink.start === undefined ? () => undefined
        : (publicController) => Reflect.apply(sink.start, thisValue, [publicController]);
    const write = sink.write === undefined ? () => resolvedWith(undefined)
        : (chunk) => promiseCall(sink.write, thisValue, [chunk, publicWritableController(controller)]);
    const close = sink.close === undefined ? () => resolvedWith(undefined)
        : () => promiseCall(sink.close, thisValue, []);
    const abort = sink.abort === undefined ? () => resolvedWith(undefined)
        : (reason) => promiseCall(sink.abort, thisValue, [reason]);
    setUpWritableController(stream, controller, start, write, close, abort, highWaterMark, size);
}

function publicWritableController(controller) {
    return controller.public ?? new WritableStreamDefaultController(INTERNAL, controller);
}

function writableControllerClearAlgorithms(controller) {
    controller.writeAlgorithm = undefined;
    controller.closeAlgorithm = undefined;
    controller.abortAlgorithm = undefined;
    controller.strategySize = undefined;
}

function writableControllerClose(controller) {
    enqueueValueWithSize(controller, CLOSE_SENTINEL, 0);
    writableControllerAdvanceQueueIfNeeded(controller);
}

function writableControllerError(controller, error) {
    writableControllerClearAlgorithms(controller);
    writableStartErroring(controller.stream, error);
}

function writableControllerErrorIfNeeded(controller, error) {
    if (controller.stream.state === "writable") {
        writableControllerError(controller, error);
    }
}

function writableControllerChunkSize(controller, chunk) {
    if (controller.strategySize === undefined) {
        return 1;
    }
    try {
        return controller.strategySize(chunk);
    } catch (error) {
        writableControllerErrorIfNeeded(controller, error);
        return 1;
    }
}

function writableControllerDesiredSize(controller) {
    return controller.strategyHWM - controller.queueTotalSize;
}

function writableControllerWrite(controller, chunk, chunkSize) {
    try {
        enqueueValueWithSize(controller, chunk, chunkSize);
    } catch (error) {
        writableControllerErrorIfNeeded(controller, error);
        return;
    }
    const stream = controller.stream;
    if (!writableCloseQueuedOrInFlight(stream) && stream.state === "writable") {
        writableUpdateBackpressure(stream, writableControllerDesiredSize(controller) <= 0);
    }
    writableControllerAdvanceQueueIfNeeded(controller);
}

function writableControllerAdvanceQueueIfNeeded(controller) {
    const stream = controller.stream;
    if (!controller.started || stream.inFlightWriteRequest !== undefined) {
        return;
    }
    if (stream.state === "erroring") {
        writableFinishErroring(stream);
        return;
    }
    if (controller.queue.length === 0) {
        return;
    }
    const value = peekQueueValue(controller);
    if (value === CLOSE_SENTINEL) {
        writableControllerProcessClose(controller);
    } else {
        writableControllerProcessWrite(controller, value);
    }
}

function writableControllerProcessClose(controller) {
    const stream = controller.stream;
    stream.inFlightCloseRequest = stream.closeRequest;
    stream.closeRequest = undefined;
    dequeueValue(controller);
    const sinkClosePromise = controller.closeAlgorithm();
    writableControllerClearAlgorithms(controller);
    uponPromise(sinkClosePromise, () => writableFinishInFlightClose(stream),
        (reason) => writableFinishInFlightCloseWithError(stream, reason));
}

function writableControllerProcessWrite(controller, chunk) {
    const stream = controller.stream;
    stream.inFlightWriteRequest = stream.writeRequests.shift();
    uponPromise(controller.writeAlgorithm(chunk), () => {
        writableFinishInFlightWrite(stream);
        dequeueValue(controller);
        if (!writableCloseQueuedOrInFlight(stream) && stream.state === "writable") {
            writableUpdateBackpressure(stream, writableControllerDesiredSize(controller) <= 0);
        }
        writableControllerAdvanceQueueIfNeeded(controller);
    }, (reason) => {
        if (stream.state === "writable") {
            writableControllerClearAlgorithms(controller);
        }
        writableFinishInFlightWriteWithError(stream, reason);
    });
}
