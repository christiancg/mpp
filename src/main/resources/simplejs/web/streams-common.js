const INTERNAL = Symbol("internal");
const NativePromise = Promise;
const promiseThen = Promise.prototype.then;
const promiseAll = Promise.all;
const enqueueMicrotask = queueMicrotask;

function newPromise() {
    let resolve;
    let reject;
    const promise = new NativePromise((onResolve, onReject) => {
        resolve = onResolve;
        reject = onReject;
    });
    return { promise, resolve, reject };
}

function resolvedWith(value) {
    return new NativePromise((resolve) => resolve(value));
}

function rejectedWith(reason) {
    const promise = new NativePromise((_, reject) => reject(reason));
    markHandled(promise);
    return promise;
}

function markHandled(promise) {
    Reflect.apply(promiseThen, promise, [undefined, () => undefined]);
}

function upon(promise, onFulfilled, onRejected) {
    return Reflect.apply(promiseThen, promise, [onFulfilled, onRejected]);
}

function waitForAll(promises) {
    return Reflect.apply(promiseAll, NativePromise, [promises]);
}

function uponFulfilment(promise, onFulfilled) {
    return upon(promise, onFulfilled, undefined);
}

function uponRejection(promise, onRejected) {
    return upon(promise, undefined, onRejected);
}

function trackedPromise() {
    const tracked = { pending: true };
    tracked.promise = new NativePromise((resolve, reject) => {
        tracked.resolve = (value) => {
            if (tracked.pending) {
                tracked.pending = false;
                resolve(value);
            }
        };
        tracked.reject = (reason) => {
            if (tracked.pending) {
                tracked.pending = false;
                reject(reason);
            }
        };
    });
    return tracked;
}

function resolvedTracked(value) {
    const tracked = trackedPromise();
    tracked.resolve(value);
    return tracked;
}

function rejectedTracked(reason) {
    const tracked = trackedPromise();
    tracked.reject(reason);
    markHandled(tracked.promise);
    return tracked;
}

function transformPromise(promise, onFulfilled, onRejected) {
    return upon(promise, onFulfilled, onRejected);
}

function queueMicro(task) {
    enqueueMicrotask(task);
}

function isObject(value) {
    return (typeof value === "object" && value !== null) || typeof value === "function";
}

function typeError(message) {
    return new TypeError(message);
}

function rangeError(message) {
    return new RangeError(message);
}

function memberOf(dictionary, name) {
    return dictionary === undefined || dictionary === null ? undefined : dictionary[name];
}

function dictionaryOf(value, context) {
    if (value !== undefined && value !== null && !isObject(value)) {
        throw typeError(`${context} must be an object`);
    }
    return value;
}

function callbackOf(value, context) {
    if (value === undefined) {
        return undefined;
    }
    if (typeof value !== "function") {
        throw typeError(`${context} must be a function`);
    }
    return value;
}

function invokeSync(method, thisValue, args) {
    return method === undefined ? undefined : Reflect.apply(method, thisValue, args);
}

function promiseCall(method, thisValue, args) {
    if (method === undefined) {
        return resolvedWith(undefined);
    }
    try {
        return resolvedWith(Reflect.apply(method, thisValue, args));
    } catch (error) {
        return rejectedWith(error);
    }
}

function unrestrictedDouble(value) {
    return Number(value);
}

function enforceRangeUnsigned(value, context) {
    const number = Number(value);
    if (!Number.isFinite(number)) {
        throw typeError(`${context} must be a finite number`);
    }
    const integer = Math.trunc(number);
    if (integer < 0 || integer > Number.MAX_SAFE_INTEGER) {
        throw typeError(`${context} is out of range`);
    }
    return integer;
}

function extractHighWaterMark(strategy, defaultMark) {
    const mark = memberOf(strategy, "highWaterMark");
    if (mark === undefined) {
        return defaultMark;
    }
    const number = unrestrictedDouble(mark);
    if (Number.isNaN(number) || number < 0) {
        throw rangeError("highWaterMark must be a non-negative number");
    }
    return number;
}

function extractSizeAlgorithm(strategy) {
    const size = callbackOf(memberOf(strategy, "size"), "size");
    return size === undefined ? () => 1 : (chunk) => Reflect.apply(size, undefined, [chunk]);
}

function strategyOf(value, context) {
    const strategy = dictionaryOf(value, context);
    const highWaterMark = memberOf(strategy, "highWaterMark");
    const size = memberOf(strategy, "size");
    return {
        highWaterMark: highWaterMark === undefined ? undefined : unrestrictedDouble(highWaterMark),
        size: callbackOf(size, `${context}.size`),
    };
}

function isNonNegativeNumber(value) {
    return typeof value === "number" && !Number.isNaN(value) && value >= 0;
}

function dequeueValue(container) {
    const pair = container.queue.shift();
    container.queueTotalSize = Math.max(0, container.queueTotalSize - pair.size);
    return pair.value;
}

function enqueueValueWithSize(container, value, size) {
    if (!isNonNegativeNumber(size) || size === Infinity) {
        throw rangeError("The chunk size must be a finite, non-negative number");
    }
    container.queue.push({ value, size });
    container.queueTotalSize += size;
}

function peekQueueValue(container) {
    return container.queue[0].value;
}

function resetQueue(container) {
    container.queue = [];
    container.queueTotalSize = 0;
}

function isDetached(buffer) {
    return buffer.detached === true;
}

function transferArrayBuffer(buffer) {
    if (isDetached(buffer)) {
        throw typeError("The ArrayBuffer is detached");
    }
    return buffer.transfer();
}

function canTransfer(buffer) {
    return !isDetached(buffer) && !(typeof SharedArrayBuffer === "function" && buffer instanceof SharedArrayBuffer);
}

function cloneAsUint8Array(view) {
    const copy = new Uint8Array(view.byteLength);
    copy.set(new Uint8Array(view.buffer, view.byteOffset, view.byteLength));
    return copy;
}

function copyBytes(destination, destinationOffset, source, sourceOffset, length) {
    new Uint8Array(destination, destinationOffset, length).set(new Uint8Array(source, sourceOffset, length));
}

function webIdlClass(constructor, tag) {
    const prototype = constructor.prototype;
    for (const key of Reflect.ownKeys(prototype)) {
        if (key === "constructor") {
            continue;
        }
        const descriptor = Reflect.getOwnPropertyDescriptor(prototype, key);
        if (typeof key === "string") {
            descriptor.enumerable = true;
            Reflect.defineProperty(prototype, key, descriptor);
        }
    }
    Reflect.defineProperty(prototype, Symbol.toStringTag, { value: tag, configurable: true });
    return constructor;
}

class ByteLengthQueuingStrategy {
    #highWaterMark;

    constructor(init) {
        if (!isObject(init)) {
            throw typeError("ByteLengthQueuingStrategy needs an object with a highWaterMark");
        }
        const mark = init.highWaterMark;
        if (mark === undefined) {
            throw typeError("highWaterMark is required");
        }
        this.#highWaterMark = unrestrictedDouble(mark);
    }

    get highWaterMark() {
        if (!(#highWaterMark in this)) {
            throw typeError("Illegal invocation");
        }
        return this.#highWaterMark;
    }

    get size() {
        if (!(#highWaterMark in this)) {
            throw typeError("Illegal invocation");
        }
        return byteLengthSize;
    }
}

class CountQueuingStrategy {
    #highWaterMark;

    constructor(init) {
        if (!isObject(init)) {
            throw typeError("CountQueuingStrategy needs an object with a highWaterMark");
        }
        const mark = init.highWaterMark;
        if (mark === undefined) {
            throw typeError("highWaterMark is required");
        }
        this.#highWaterMark = unrestrictedDouble(mark);
    }

    get highWaterMark() {
        if (!(#highWaterMark in this)) {
            throw typeError("Illegal invocation");
        }
        return this.#highWaterMark;
    }

    get size() {
        if (!(#highWaterMark in this)) {
            throw typeError("Illegal invocation");
        }
        return countSize;
    }
}

const byteLengthSize = {
    size(chunk) {
        return chunk.byteLength;
    },
}.size;

const countSize = {
    size() {
        return 1;
    },
}.size;
