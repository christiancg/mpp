// noinspection ES6UnusedImports
import EventEmitter from "events";

function isReadable(stream) {
    if (typeof stream?.readable !== "boolean") {
        return null;
    }
    return Boolean(stream && stream.readable !== false && isReadableNodeStream(stream) && !stream.destroyed
        && !stream._readableState?.endEmitted);
}

function isWritable(stream) {
    if (typeof stream?.writable !== "boolean") {
        return null;
    }
    return Boolean(stream && isWritableNodeStream(stream) && stream.writable !== false && !stream.destroyed
        && !stream._writableState?.ending);
}

function isErrored(stream) {
    return Boolean(stream && (stream._readableState?.errored || stream._writableState?.errored));
}

function isDisturbed(stream) {
    return Boolean(stream && (stream._readableState?.dataEmitted || stream._readableState?.destroyed
        || stream._readableState?.errored));
}

function getDefaultHighWaterMark(objectMode) {
    return objectMode ? defaultObjectHighWaterMark : defaultHighWaterMark;
}

function setDefaultHighWaterMark(objectMode, value) {
    if (!Number.isInteger(value) || value < 0) {
        throw streamError(RangeError, "ERR_OUT_OF_RANGE", `The value of "value" is out of range. Received ${value}`);
    }
    if (!objectMode) {
        defaultHighWaterMark = value;
    }
}

Object.assign(Readable, { fromWeb: readableFromWeb, toWeb: readableToWeb, isDisturbed });
Object.assign(Writable, { fromWeb: writableFromWeb, toWeb: writableToWeb });

export default (natives) => {
    zlibNatives = natives;
    const promises = { pipeline: pipelinePromise, finished: finishedPromise };
    Object.assign(Stream, {
        Stream, Readable, Writable, Duplex, Transform, PassThrough, pipeline, finished, addAbortSignal, promises,
        isReadable, isWritable, isErrored, isDisturbed, getDefaultHighWaterMark, setDefaultHighWaterMark,
    });
    Reflect.defineProperty(Stream, "internals", {
        value: { fsReadStream, fsWriteStream, zlibClasses, zlibCallback },
    });
    return Stream;
};
