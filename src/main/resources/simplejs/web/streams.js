const STREAM_CLASSES = {
    ReadableStream, ReadableStreamDefaultReader, ReadableStreamBYOBReader, ReadableStreamDefaultController,
    ReadableByteStreamController, ReadableStreamBYOBRequest, WritableStream, WritableStreamDefaultWriter,
    WritableStreamDefaultController, TransformStream, TransformStreamDefaultController, ByteLengthQueuingStrategy,
    CountQueuingStrategy, TextEncoderStream, TextDecoderStream, CompressionStream, DecompressionStream,
};

for (const [name, constructor] of Object.entries(STREAM_CLASSES)) {
    webIdlClass(constructor, name);
}
Reflect.defineProperty(ReadableStream.prototype, Symbol.asyncIterator, {
    value: ReadableStream.prototype.values, writable: true, configurable: true,
});

function byteStreamOfBytes(bytes) {
    let sent = false;
    let stream;
    const pull = () => {
        if (!sent) {
            sent = true;
            if (bytes.byteLength > 0) {
                byteControllerEnqueue(stream.controller, bytes);
            }
            byteControllerClose(stream.controller);
            if (stream.controller.pendingPullIntos.length > 0) {
                byteControllerRespond(stream.controller, 0);
            }
        }
        return resolvedWith(undefined);
    };
    stream = createReadableByteStream(() => undefined, pull, () => resolvedWith(undefined));
    return publicReadable(stream);
}

function byteStreamOfPulls(nextChunk, cancel) {
    let stream;
    const pull = () => transformPromise(resolvedWith(nextChunk()), (chunk) => {
        const controller = stream.controller;
        if (chunk === null || chunk === undefined) {
            byteControllerClose(controller);
            if (controller.pendingPullIntos.length > 0) {
                byteControllerRespond(controller, 0);
            }
        } else if (chunk.byteLength > 0) {
            byteControllerEnqueue(controller, chunk);
        }
    });
    stream = createReadableByteStream(() => undefined, pull, (reason) => resolvedWith(cancel(reason)));
    return publicReadable(stream);
}

function readAllBytes(value) {
    const stream = readableRecordOf(value);
    if (stream === undefined) {
        return rejectedWith(typeError("Expected a ReadableStream"));
    }
    let reader;
    try {
        reader = acquireDefaultReader(stream);
    } catch (error) {
        return rejectedWith(error);
    }
    const chunks = [];
    let total = 0;
    return new NativePromise((resolve, reject) => {
        const step = () => defaultReaderRead(reader, {
            chunkSteps: (chunk) => {
                if (!(chunk instanceof Uint8Array)) {
                    const error = typeError("Received non-Uint8Array chunk");
                    readerGenericCancel(reader, error);
                    reject(error);
                    return;
                }
                chunks.push(chunk);
                total += chunk.byteLength;
                queueMicro(step);
            },
            closeSteps: () => {
                const bytes = new Uint8Array(total);
                let offset = 0;
                for (const chunk of chunks) {
                    bytes.set(chunk, offset);
                    offset += chunk.byteLength;
                }
                resolve(bytes);
            },
            errorSteps: reject,
        });
        step();
    });
}

function pumpStream(value, onChunk, onEnd, onError) {
    const stream = readableThis(value);
    const reader = acquireDefaultReader(stream);
    const step = () => defaultReaderRead(reader, {
        chunkSteps: (chunk) => {
            if (!(chunk instanceof Uint8Array)) {
                const error = typeError("Received non-Uint8Array chunk");
                readerGenericCancel(reader, error);
                onError(error);
                return;
            }
            if (onChunk(chunk)) {
                queueMicro(step);
            } else {
                readerGenericCancel(reader, undefined);
            }
        },
        closeSteps: () => onEnd(),
        errorSteps: (error) => onError(error),
    });
    step();
}

function consumedByteStream() {
    const stream = createReadableByteStream(() => undefined, () => resolvedWith(undefined),
        () => resolvedWith(undefined));
    acquireDefaultReader(stream);
    stream.disturbed = true;
    byteControllerClose(stream.controller);
    return publicReadable(stream);
}

function installCodecNatives(natives) {
    codecNatives = natives;
    return {};
}

function streamState(value) {
    const stream = readableRecordOf(value);
    return stream === undefined ? undefined : { locked: isReadableLocked(stream), disturbed: stream.disturbed };
}

export default (natives) => ({
    ...installCodecNatives(natives),
    ...STREAM_CLASSES,
    internals: {
        byteStreamOfBytes, byteStreamOfPulls, consumedByteStream, pumpStream, readAllBytes, streamState,
        teeStream: (value) => readableTee(readableThis(value)).map(publicReadable),
    },
});
