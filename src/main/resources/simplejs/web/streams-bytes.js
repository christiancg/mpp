let byteControllerRecordOf;
let byobReaderRecordOf;
let byobRequestRecordOf;

const TYPED_ARRAY_TAG = Reflect.getOwnPropertyDescriptor(Reflect.getPrototypeOf(Uint8Array.prototype),
    Symbol.toStringTag).get;
const TYPED_ARRAYS = {
    Int8Array, Uint8Array, Uint8ClampedArray, Int16Array, Uint16Array, Int32Array, Uint32Array, Float32Array,
    Float64Array, BigInt64Array, BigUint64Array,
};

function typedArrayName(view) {
    return Reflect.apply(TYPED_ARRAY_TAG, view, []);
}

function arrayBufferViewOf(value, context) {
    if (!ArrayBuffer.isView(value)) {
        throw typeError(`${context} must be an ArrayBufferView`);
    }
    return value;
}

function readableHasByobReader(stream) {
    return stream.reader !== undefined && stream.reader.kind === "byob";
}

function readableNumReadIntoRequests(stream) {
    return stream.reader.readIntoRequests.length;
}

function readableAddReadIntoRequest(stream, request) {
    stream.reader.readIntoRequests.push(request);
}

function readableFulfillReadIntoRequest(stream, chunk, done) {
    const request = stream.reader.readIntoRequests.shift();
    if (done) {
        request.closeSteps(chunk);
    } else {
        request.chunkSteps(chunk);
    }
}

function newByteControllerRecord() {
    return {
        kind: "bytes", stream: undefined, autoAllocateChunkSize: undefined, byobRequest: null,
        cancelAlgorithm: undefined, pullAlgorithm: undefined, closeRequested: false, pullAgain: false,
        pulling: false, pendingPullIntos: [], queue: [], queueTotalSize: 0, started: false, strategyHWM: 0,
        cancelSteps: undefined, pullSteps: undefined, releaseSteps: undefined,
    };
}

function setUpByteController(stream, controller, start, pull, cancel, highWaterMark, autoAllocateChunkSize) {
    controller.stream = stream;
    controller.pullAgain = false;
    controller.pulling = false;
    controller.byobRequest = null;
    resetQueue(controller);
    controller.closeRequested = false;
    controller.started = false;
    controller.strategyHWM = highWaterMark;
    controller.pullAlgorithm = pull;
    controller.cancelAlgorithm = cancel;
    controller.autoAllocateChunkSize = autoAllocateChunkSize;
    controller.pendingPullIntos = [];
    controller.cancelSteps = (reason) => {
        byteControllerClearPendingPullIntos(controller);
        resetQueue(controller);
        const result = controller.cancelAlgorithm(reason);
        byteControllerClearAlgorithms(controller);
        return result;
    };
    controller.pullSteps = (request) => byteControllerPullSteps(controller, request);
    controller.releaseSteps = () => {
        if (controller.pendingPullIntos.length > 0) {
            const first = controller.pendingPullIntos[0];
            first.readerType = "none";
            controller.pendingPullIntos = [first];
        }
    };
    stream.controller = controller;
    const startResult = start(publicByteController(controller));
    uponPromise(resolvedWith(startResult), () => {
        controller.started = true;
        byteControllerCallPullIfNeeded(controller);
    }, (error) => byteControllerError(controller, error));
}

function setUpByteControllerFromSource(stream, source, highWaterMark) {
    const controller = newByteControllerRecord();
    const thisValue = source.source;
    const start = source.start === undefined ? () => undefined
        : (publicController) => Reflect.apply(source.start, thisValue, [publicController]);
    const pull = source.pull === undefined ? () => resolvedWith(undefined)
        : () => promiseCall(source.pull, thisValue, [publicByteController(controller)]);
    const cancel = source.cancel === undefined ? () => resolvedWith(undefined)
        : (reason) => promiseCall(source.cancel, thisValue, [reason]);
    if (source.autoAllocateChunkSize === 0) {
        throw typeError("autoAllocateChunkSize must be greater than 0");
    }
    setUpByteController(stream, controller, start, pull, cancel, highWaterMark, source.autoAllocateChunkSize);
}

function createReadableByteStream(start, pull, cancel) {
    const stream = newReadableRecord();
    const controller = newByteControllerRecord();
    setUpByteController(stream, controller, start, pull, cancel, 0, undefined);
    return stream;
}

function publicByteController(controller) {
    return controller.public ?? new ReadableByteStreamController(INTERNAL, controller);
}

function byteControllerPullSteps(controller, request) {
    const stream = controller.stream;
    if (controller.queueTotalSize > 0) {
        byteControllerFillReadRequestFromQueue(controller, request);
        return;
    }
    const size = controller.autoAllocateChunkSize;
    if (size !== undefined) {
        let buffer;
        try {
            buffer = new ArrayBuffer(size);
        } catch (error) {
            request.errorSteps(error);
            return;
        }
        controller.pendingPullIntos.push({
            buffer, bufferByteLength: size, byteOffset: 0, byteLength: size, bytesFilled: 0, minimumFill: 1,
            elementSize: 1, viewConstructor: Uint8Array, readerType: "default",
        });
    }
    readableAddReadRequest(stream, request);
    byteControllerCallPullIfNeeded(controller);
}

function byteControllerCallPullIfNeeded(controller) {
    if (!byteControllerShouldCallPull(controller)) {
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
            byteControllerCallPullIfNeeded(controller);
        }
    }, (error) => byteControllerError(controller, error));
}

function byteControllerShouldCallPull(controller) {
    const stream = controller.stream;
    if (stream.state !== "readable" || controller.closeRequested || !controller.started) {
        return false;
    }
    if (readableHasDefaultReader(stream) && readableNumReadRequests(stream) > 0) {
        return true;
    }
    if (readableHasByobReader(stream) && readableNumReadIntoRequests(stream) > 0) {
        return true;
    }
    return byteControllerDesiredSize(controller) > 0;
}

function byteControllerClearAlgorithms(controller) {
    controller.pullAlgorithm = undefined;
    controller.cancelAlgorithm = undefined;
}

function byteControllerClearPendingPullIntos(controller) {
    byteControllerInvalidateByobRequest(controller);
    controller.pendingPullIntos = [];
}

function byteControllerClose(controller) {
    const stream = controller.stream;
    if (controller.closeRequested || stream.state !== "readable") {
        return;
    }
    if (controller.queueTotalSize > 0) {
        controller.closeRequested = true;
        return;
    }
    if (controller.pendingPullIntos.length > 0) {
        const first = controller.pendingPullIntos[0];
        if (first.bytesFilled % first.elementSize !== 0) {
            const error = typeError("Insufficient bytes to fill elements in the given buffer");
            byteControllerError(controller, error);
            throw error;
        }
    }
    byteControllerClearAlgorithms(controller);
    readableClose(stream);
}

function byteControllerCommitPullIntoDescriptor(stream, descriptor) {
    let done = false;
    if (stream.state === "closed") {
        done = true;
    }
    const filledView = byteControllerConvertPullIntoDescriptor(descriptor);
    if (descriptor.readerType === "default") {
        readableFulfillReadRequest(stream, filledView, done);
    } else {
        readableFulfillReadIntoRequest(stream, filledView, done);
    }
}

function byteControllerConvertPullIntoDescriptor(descriptor) {
    const buffer = transferArrayBuffer(descriptor.buffer);
    return new descriptor.viewConstructor(buffer, descriptor.byteOffset,
        descriptor.bytesFilled / descriptor.elementSize);
}

function byteControllerEnqueue(controller, chunk) {
    const stream = controller.stream;
    if (controller.closeRequested || stream.state !== "readable") {
        return;
    }
    const { buffer, byteOffset, byteLength } = chunk;
    if (isDetached(buffer)) {
        throw typeError("The chunk's buffer is detached");
    }
    const transferred = transferArrayBuffer(buffer);
    if (controller.pendingPullIntos.length > 0) {
        const first = controller.pendingPullIntos[0];
        if (isDetached(first.buffer)) {
            throw typeError("The BYOB request's buffer has been detached");
        }
        byteControllerInvalidateByobRequest(controller);
        first.buffer = transferArrayBuffer(first.buffer);
        if (first.readerType === "none") {
            byteControllerEnqueueDetachedPullIntoToQueue(controller, first);
        }
    }
    if (readableHasDefaultReader(stream)) {
        byteControllerProcessReadRequestsUsingQueue(controller);
        if (readableNumReadRequests(stream) === 0) {
            byteControllerEnqueueChunkToQueue(controller, transferred, byteOffset, byteLength);
        } else {
            if (controller.pendingPullIntos.length > 0) {
                byteControllerShiftPendingPullInto(controller);
            }
            readableFulfillReadRequest(stream, new Uint8Array(transferred, byteOffset, byteLength), false);
        }
    } else if (readableHasByobReader(stream)) {
        byteControllerEnqueueChunkToQueue(controller, transferred, byteOffset, byteLength);
        for (const filled of byteControllerProcessPullIntoDescriptorsUsingQueue(controller)) {
            byteControllerCommitPullIntoDescriptor(stream, filled);
        }
    } else {
        byteControllerEnqueueChunkToQueue(controller, transferred, byteOffset, byteLength);
    }
    byteControllerCallPullIfNeeded(controller);
}

function byteControllerEnqueueChunkToQueue(controller, buffer, byteOffset, byteLength) {
    controller.queue.push({ buffer, byteOffset, byteLength });
    controller.queueTotalSize += byteLength;
}

function byteControllerEnqueueClonedChunkToQueue(controller, buffer, byteOffset, byteLength) {
    let clone;
    try {
        clone = buffer.slice(byteOffset, byteOffset + byteLength);
    } catch (error) {
        byteControllerError(controller, error);
        throw error;
    }
    byteControllerEnqueueChunkToQueue(controller, clone, 0, byteLength);
}

function byteControllerEnqueueDetachedPullIntoToQueue(controller, descriptor) {
    if (descriptor.bytesFilled > 0) {
        byteControllerEnqueueClonedChunkToQueue(controller, descriptor.buffer, descriptor.byteOffset,
            descriptor.bytesFilled);
    }
    byteControllerShiftPendingPullInto(controller);
}

function byteControllerError(controller, error) {
    const stream = controller.stream;
    if (stream.state !== "readable") {
        return;
    }
    byteControllerClearPendingPullIntos(controller);
    resetQueue(controller);
    byteControllerClearAlgorithms(controller);
    readableError(stream, error);
}

function byteControllerFillHeadPullIntoDescriptor(controller, size, descriptor) {
    descriptor.bytesFilled += size;
}

function byteControllerFillPullIntoDescriptorFromQueue(controller, descriptor) {
    const maxBytesToCopy = Math.min(controller.queueTotalSize, descriptor.byteLength - descriptor.bytesFilled);
    const maxBytesFilled = descriptor.bytesFilled + maxBytesToCopy;
    let remaining = maxBytesToCopy;
    let ready = false;
    const maxAlignedBytes = maxBytesFilled - (maxBytesFilled % descriptor.elementSize);
    if (maxAlignedBytes >= descriptor.minimumFill) {
        remaining = maxAlignedBytes - descriptor.bytesFilled;
        ready = true;
    }
    const queue = controller.queue;
    while (remaining > 0) {
        const head = queue[0];
        const bytesToCopy = Math.min(remaining, head.byteLength);
        const destinationStart = descriptor.byteOffset + descriptor.bytesFilled;
        copyBytes(descriptor.buffer, destinationStart, head.buffer, head.byteOffset, bytesToCopy);
        if (head.byteLength === bytesToCopy) {
            queue.shift();
        } else {
            head.byteOffset += bytesToCopy;
            head.byteLength -= bytesToCopy;
        }
        controller.queueTotalSize -= bytesToCopy;
        byteControllerFillHeadPullIntoDescriptor(controller, bytesToCopy, descriptor);
        remaining -= bytesToCopy;
    }
    return ready;
}

function byteControllerFillReadRequestFromQueue(controller, request) {
    const entry = controller.queue.shift();
    controller.queueTotalSize -= entry.byteLength;
    byteControllerHandleQueueDrain(controller);
    request.chunkSteps(new Uint8Array(entry.buffer, entry.byteOffset, entry.byteLength));
}

function byteControllerGetByobRequest(controller) {
    if (controller.byobRequest === null && controller.pendingPullIntos.length > 0) {
        const first = controller.pendingPullIntos[0];
        const view = new Uint8Array(first.buffer, first.byteOffset + first.bytesFilled,
            first.byteLength - first.bytesFilled);
        controller.byobRequest = new ReadableStreamBYOBRequest(INTERNAL, { controller, view });
    }
    return controller.byobRequest;
}

function byteControllerDesiredSize(controller) {
    const state = controller.stream.state;
    if (state === "errored") {
        return null;
    }
    if (state === "closed") {
        return 0;
    }
    return controller.strategyHWM - controller.queueTotalSize;
}

function byteControllerHandleQueueDrain(controller) {
    if (controller.queueTotalSize === 0 && controller.closeRequested) {
        byteControllerClearAlgorithms(controller);
        readableClose(controller.stream);
    } else {
        byteControllerCallPullIfNeeded(controller);
    }
}

function byteControllerInvalidateByobRequest(controller) {
    if (controller.byobRequest === null) {
        return;
    }
    const request = byobRequestRecordOf(controller.byobRequest);
    request.controller = undefined;
    request.view = null;
    controller.byobRequest = null;
}

function byteControllerProcessPullIntoDescriptorsUsingQueue(controller) {
    const filled = [];
    while (controller.pendingPullIntos.length > 0) {
        if (controller.queueTotalSize === 0) {
            break;
        }
        const descriptor = controller.pendingPullIntos[0];
        if (byteControllerFillPullIntoDescriptorFromQueue(controller, descriptor)) {
            byteControllerShiftPendingPullInto(controller);
            filled.push(descriptor);
        }
    }
    return filled;
}

function byteControllerProcessReadRequestsUsingQueue(controller) {
    const reader = controller.stream.reader;
    while (reader.readRequests.length > 0) {
        if (controller.queueTotalSize === 0) {
            return;
        }
        byteControllerFillReadRequestFromQueue(controller, reader.readRequests.shift());
    }
}

function byteControllerPullInto(controller, view, min, request) {
    const stream = controller.stream;
    const name = typedArrayName(view);
    const elementSize = name === undefined ? 1 : view.BYTES_PER_ELEMENT;
    const viewConstructor = name === undefined ? DataView : TYPED_ARRAYS[name];
    const minimumFill = min * elementSize;
    const byteOffset = view.byteOffset;
    const byteLength = view.byteLength;
    let buffer;
    try {
        buffer = transferArrayBuffer(view.buffer);
    } catch (error) {
        request.errorSteps(error);
        return;
    }
    const descriptor = {
        buffer, bufferByteLength: buffer.byteLength, byteOffset, byteLength, bytesFilled: 0, minimumFill,
        elementSize, viewConstructor, readerType: "byob",
    };
    if (controller.pendingPullIntos.length > 0) {
        controller.pendingPullIntos.push(descriptor);
        readableAddReadIntoRequest(stream, request);
        return;
    }
    if (stream.state === "closed") {
        request.closeSteps(new viewConstructor(descriptor.buffer, descriptor.byteOffset, 0));
        return;
    }
    if (controller.queueTotalSize > 0) {
        if (byteControllerFillPullIntoDescriptorFromQueue(controller, descriptor)) {
            const filledView = byteControllerConvertPullIntoDescriptor(descriptor);
            byteControllerHandleQueueDrain(controller);
            request.chunkSteps(filledView);
            return;
        }
        if (controller.closeRequested) {
            const error = typeError("Insufficient bytes to fill elements in the given buffer");
            byteControllerError(controller, error);
            request.errorSteps(error);
            return;
        }
    }
    controller.pendingPullIntos.push(descriptor);
    readableAddReadIntoRequest(stream, request);
    byteControllerCallPullIfNeeded(controller);
}
