let transformRecordOf;
let transformControllerRecordOf;

function transformerOf(value) {
    if (value === undefined) {
        return { transformer: null };
    }
    if (!isObject(value)) {
        throw typeError("The transformer must be an object");
    }
    const transformer = {
        transformer: value,
        cancel: callbackOf(value.cancel, "cancel"),
        flush: callbackOf(value.flush, "flush"),
    };
    if (value.readableType !== undefined) {
        throw rangeError("Invalid readableType specified");
    }
    transformer.start = callbackOf(value.start, "start");
    transformer.transform = callbackOf(value.transform, "transform");
    if (value.writableType !== undefined) {
        throw rangeError("Invalid writableType specified");
    }
    return transformer;
}

function initializeTransformStream(stream, startPromise, writableHWM, writableSize, readableHWM, readableSize) {
    const start = () => startPromise;
    stream.writable = createWritableStream(start, (chunk) => transformSinkWrite(stream, chunk),
        () => transformSinkClose(stream), (reason) => transformSinkAbort(stream, reason), writableHWM, writableSize);
    stream.readable = createReadableStream(start, () => transformSourcePull(stream),
        (reason) => transformSourceCancel(stream, reason), readableHWM, readableSize);
    stream.backpressure = undefined;
    stream.backpressureChange = undefined;
    transformSetBackpressure(stream, true);
    stream.controller = undefined;
}

function transformError(stream, error) {
    defaultControllerError(stream.readable.controller, error);
    transformErrorWritableAndUnblockWrite(stream, error);
}

function transformErrorWritableAndUnblockWrite(stream, error) {
    transformControllerClearAlgorithms(stream.controller);
    writableControllerErrorIfNeeded(stream.writable.controller, error);
    transformUnblockWrite(stream);
}

function transformUnblockWrite(stream) {
    if (stream.backpressure) {
        transformSetBackpressure(stream, false);
    }
}

function transformSetBackpressure(stream, backpressure) {
    if (stream.backpressureChange !== undefined) {
        stream.backpressureChange.resolve(undefined);
    }
    stream.backpressureChange = newPromise();
    stream.backpressure = backpressure;
}

function setUpTransformController(stream, controller, transform, flush, cancel) {
    controller.stream = stream;
    stream.controller = controller;
    controller.transformAlgorithm = transform;
    controller.flushAlgorithm = flush;
    controller.cancelAlgorithm = cancel;
    controller.finish = undefined;
}

function setUpTransformControllerFromTransformer(stream, transformer) {
    const controller = { stream: undefined };
    const thisValue = transformer.transformer;
    const publicController = () => publicTransformController(controller);
    const transform = transformer.transform === undefined
        ? (chunk) => {
            try {
                transformControllerEnqueue(controller, chunk);
                return resolvedWith(undefined);
            } catch (error) {
                return rejectedWith(error);
            }
        }
        : (chunk) => promiseCall(transformer.transform, thisValue, [chunk, publicController()]);
    const flush = transformer.flush === undefined ? () => resolvedWith(undefined)
        : () => promiseCall(transformer.flush, thisValue, [publicController()]);
    const cancel = transformer.cancel === undefined ? () => resolvedWith(undefined)
        : (reason) => promiseCall(transformer.cancel, thisValue, [reason]);
    setUpTransformController(stream, controller, transform, flush, cancel);
    return controller;
}

function publicTransformController(controller) {
    return controller.public ?? new TransformStreamDefaultController(INTERNAL, controller);
}

function transformControllerClearAlgorithms(controller) {
    controller.transformAlgorithm = undefined;
    controller.flushAlgorithm = undefined;
    controller.cancelAlgorithm = undefined;
}

function transformControllerEnqueue(controller, chunk) {
    const stream = controller.stream;
    const readableController = stream.readable.controller;
    if (!defaultControllerCanCloseOrEnqueue(readableController)) {
        throw typeError("Readable side is not in a state that permits enqueue");
    }
    try {
        defaultControllerEnqueue(readableController, chunk);
    } catch (error) {
        transformErrorWritableAndUnblockWrite(stream, error);
        throw stream.readable.storedError;
    }
    const backpressure = defaultControllerHasBackpressure(readableController);
    if (backpressure !== stream.backpressure) {
        transformSetBackpressure(stream, true);
    }
}

function transformControllerPerformTransform(controller, chunk) {
    return transformPromise(controller.transformAlgorithm(chunk), undefined, (reason) => {
        transformError(controller.stream, reason);
        throw reason;
    });
}

function transformControllerTerminate(controller) {
    const stream = controller.stream;
    defaultControllerClose(stream.readable.controller);
    transformErrorWritableAndUnblockWrite(stream, typeError("TransformStream terminated"));
}

function transformSinkWrite(stream, chunk) {
    const controller = stream.controller;
    if (stream.backpressure) {
        return transformPromise(stream.backpressureChange.promise, () => {
            const writable = stream.writable;
            if (writable.state === "erroring") {
                throw writable.storedError;
            }
            return transformControllerPerformTransform(controller, chunk);
        });
    }
    return transformControllerPerformTransform(controller, chunk);
}

function transformSinkAbort(stream, reason) {
    const controller = stream.controller;
    if (controller.finish !== undefined) {
        return controller.finish.promise;
    }
    const readable = stream.readable;
    controller.finish = newPromise();
    const cancelPromise = controller.cancelAlgorithm(reason);
    transformControllerClearAlgorithms(controller);
    uponPromise(cancelPromise, () => {
        if (readable.state === "errored") {
            controller.finish.reject(readable.storedError);
        } else {
            defaultControllerError(readable.controller, reason);
            controller.finish.resolve(undefined);
        }
    }, (error) => {
        defaultControllerError(readable.controller, error);
        controller.finish.reject(error);
    });
    return controller.finish.promise;
}

function transformSinkClose(stream) {
    const controller = stream.controller;
    if (controller.finish !== undefined) {
        return controller.finish.promise;
    }
    const readable = stream.readable;
    controller.finish = newPromise();
    const flushPromise = controller.flushAlgorithm();
    transformControllerClearAlgorithms(controller);
    uponPromise(flushPromise, () => {
        if (readable.state === "errored") {
            controller.finish.reject(readable.storedError);
        } else {
            defaultControllerClose(readable.controller);
            controller.finish.resolve(undefined);
        }
    }, (error) => {
        defaultControllerError(readable.controller, error);
        controller.finish.reject(error);
    });
    return controller.finish.promise;
}

function transformSourcePull(stream) {
    transformSetBackpressure(stream, false);
    return stream.backpressureChange.promise;
}

function transformSourceCancel(stream, reason) {
    const controller = stream.controller;
    if (controller.finish !== undefined) {
        return controller.finish.promise;
    }
    const writable = stream.writable;
    controller.finish = newPromise();
    const cancelPromise = controller.cancelAlgorithm(reason);
    transformControllerClearAlgorithms(controller);
    uponPromise(cancelPromise, () => {
        if (writable.state === "errored") {
            controller.finish.reject(writable.storedError);
        } else {
            writableControllerErrorIfNeeded(writable.controller, reason);
            transformUnblockWrite(stream);
            controller.finish.resolve(undefined);
        }
    }, (error) => {
        writableControllerErrorIfNeeded(writable.controller, error);
        transformUnblockWrite(stream);
        controller.finish.reject(error);
    });
    return controller.finish.promise;
}

class TransformStream {
    #record;

    constructor(transformer = undefined, writableStrategy = undefined, readableStrategy = undefined) {
        if (transformer !== undefined && !isObject(transformer)) {
            throw typeError("The transformer must be an object");
        }
        const writableQueuing = queuingStrategyOf(writableStrategy);
        const readableQueuing = queuingStrategyOf(readableStrategy);
        const definition = transformerOf(transformer);
        const readableHWM = extractHighWaterMark(readableQueuing, 0);
        const readableSize = extractSizeAlgorithm(readableQueuing);
        const writableHWM = extractHighWaterMark(writableQueuing, 1);
        const writableSize = extractSizeAlgorithm(writableQueuing);
        const stream = { public: this };
        this.#record = stream;
        const startPromise = newPromise();
        initializeTransformStream(stream, startPromise.promise, writableHWM, writableSize, readableHWM, readableSize);
        const controller = setUpTransformControllerFromTransformer(stream, definition);
        if (definition.start === undefined) {
            startPromise.resolve(undefined);
        } else {
            startPromise.resolve(Reflect.apply(definition.start, definition.transformer,
                [publicTransformController(controller)]));
        }
    }

    static {
        transformRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get readable() {
        return publicReadable(transformThis(this).readable);
    }

    get writable() {
        return publicWritable(transformThis(this).writable);
    }
}

function transformThis(value) {
    const stream = transformRecordOf(value);
    if (stream === undefined) {
        throw typeError("Illegal invocation");
    }
    return stream;
}

class TransformStreamDefaultController {
    #record;

    constructor(token = undefined, record = undefined) {
        if (token !== INTERNAL) {
            throw typeError("Illegal constructor");
        }
        this.#record = record;
        record.public = this;
    }

    static {
        transformControllerRecordOf = (value) => (isObject(value) && #record in value ? value.#record : undefined);
    }

    get desiredSize() {
        return defaultControllerDesiredSize(transformControllerThis(this).stream.readable.controller);
    }

    enqueue(chunk = undefined) {
        transformControllerEnqueue(transformControllerThis(this), chunk);
    }

    error(reason = undefined) {
        transformError(transformControllerThis(this).stream, reason);
    }

    terminate() {
        transformControllerTerminate(transformControllerThis(this));
    }
}

function transformControllerThis(value) {
    const controller = transformControllerRecordOf(value);
    if (controller === undefined) {
        throw typeError("Illegal invocation");
    }
    return controller;
}
