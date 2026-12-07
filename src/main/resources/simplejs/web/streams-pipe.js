const ASYNC_ITERATOR_PROTOTYPE = Reflect.getPrototypeOf(Reflect.getPrototypeOf(Reflect.getPrototypeOf(
    (async function* empty() {
        yield undefined;
    })())));

const ABORT_SIGNAL_ABORTED = Reflect.getOwnPropertyDescriptor(AbortSignal.prototype, "aborted").get;
const ABORT_SIGNAL_REASON = Reflect.getOwnPropertyDescriptor(AbortSignal.prototype, "reason").get;
const ADD_EVENT_LISTENER = EventTarget.prototype.addEventListener;
const REMOVE_EVENT_LISTENER = EventTarget.prototype.removeEventListener;

function signalAborted(signal) {
    return Reflect.apply(ABORT_SIGNAL_ABORTED, signal, []);
}

function pipeOptionsOf(value) {
    const options = dictionaryOf(value, "options");
    const preventAbort = Boolean(memberOf(options, "preventAbort"));
    const preventCancel = Boolean(memberOf(options, "preventCancel"));
    const preventClose = Boolean(memberOf(options, "preventClose"));
    const signal = memberOf(options, "signal");
    if (signal !== undefined) {
        try {
            signalAborted(signal);
        } catch {
            throw typeError("signal must be an AbortSignal");
        }
    }
    return { preventAbort, preventCancel, preventClose, signal };
}

function readablePipeTo(source, destination, { preventAbort, preventCancel, preventClose, signal }) {
    const reader = acquireDefaultReader(source);
    const writer = acquireDefaultWriter(destination);
    source.disturbed = true;
    let shuttingDown = false;
    let currentWrite = resolvedWith(undefined);
    const result = newPromise();
    let abortListener;

    function finalize(isError, error) {
        writableDefaultWriterRelease(writer);
        defaultReaderRelease(reader);
        if (signal !== undefined && abortListener !== undefined) {
            Reflect.apply(REMOVE_EVENT_LISTENER, signal, ["abort", abortListener]);
        }
        if (isError) {
            result.reject(error);
        } else {
            result.resolve(undefined);
        }
    }

    function waitForWritesToFinish() {
        const oldCurrentWrite = currentWrite;
        return transformPromise(currentWrite,
            () => (oldCurrentWrite !== currentWrite ? waitForWritesToFinish() : undefined));
    }

    function shutdownWithAction(action, originalIsError, originalError) {
        if (shuttingDown) {
            return;
        }
        shuttingDown = true;
        const doTheRest = () => {
            uponPromise(action(), () => finalize(originalIsError, originalError),
                (newError) => finalize(true, newError));
        };
        if (destination.state === "writable" && !writableCloseQueuedOrInFlight(destination)) {
            uponFulfilment(waitForWritesToFinish(), doTheRest);
        } else {
            doTheRest();
        }
    }

    function shutdown(isError, error) {
        if (shuttingDown) {
            return;
        }
        shuttingDown = true;
        if (destination.state === "writable" && !writableCloseQueuedOrInFlight(destination)) {
            uponFulfilment(waitForWritesToFinish(), () => finalize(isError, error));
        } else {
            finalize(isError, error);
        }
    }

    function pipeStep() {
        if (shuttingDown) {
            return resolvedWith(true);
        }
        return transformPromise(writer.ready.promise, () => new NativePromise((resolveRead, rejectRead) => {
            defaultReaderRead(reader, {
                chunkSteps: (chunk) => {
                    const written = newPromise();
                    currentWrite = written.promise;
                    queueMicro(() => {
                        if (writer.stream === undefined) {
                            written.resolve(undefined);
                        } else {
                            upon(writableDefaultWriterWrite(writer, chunk), () => written.resolve(undefined),
                                () => written.resolve(undefined));
                        }
                        resolveRead(false);
                    });
                },
                closeSteps: () => resolveRead(true),
                errorSteps: rejectRead,
            });
        }));
    }

    function pipeLoop() {
        return new NativePromise((resolveLoop, rejectLoop) => {
            const next = (done) => {
                if (done) {
                    resolveLoop();
                } else {
                    upon(pipeStep(), next, rejectLoop);
                }
            };
            next(false);
        });
    }

    if (signal !== undefined) {
        const abortAlgorithm = () => {
            const error = Reflect.apply(ABORT_SIGNAL_REASON, signal, []);
            const actions = [];
            if (!preventAbort) {
                actions.push(() => (destination.state === "writable" ? writableAbort(destination, error)
                    : resolvedWith(undefined)));
            }
            if (!preventCancel) {
                actions.push(() => (source.state === "readable" ? readableCancel(source, error)
                    : resolvedWith(undefined)));
            }
            shutdownWithAction(() => waitForAll(actions.map((action) => action())), true, error);
        };
        if (signalAborted(signal)) {
            abortAlgorithm();
            return result.promise;
        }
        abortListener = abortAlgorithm;
        Reflect.apply(ADD_EVENT_LISTENER, signal, ["abort", abortListener]);
    }

    const sourceErrored = (storedError) => {
        if (!preventAbort) {
            shutdownWithAction(() => writableAbort(destination, storedError), true, storedError);
        } else {
            shutdown(true, storedError);
        }
    };
    if (source.state === "errored") {
        sourceErrored(source.storedError);
    } else {
        uponRejection(reader.closed.promise, sourceErrored);
    }
    const destinationErrored = (storedError) => {
        if (!preventCancel) {
            shutdownWithAction(() => readableCancel(source, storedError), true, storedError);
        } else {
            shutdown(true, storedError);
        }
    };
    if (destination.state === "errored") {
        destinationErrored(destination.storedError);
    } else {
        uponRejection(writer.closed.promise, destinationErrored);
    }
    const sourceClosed = () => {
        if (!preventClose) {
            shutdownWithAction(() => writableDefaultWriterCloseWithErrorPropagation(writer), false, undefined);
        } else {
            shutdown(false, undefined);
        }
    };
    if (source.state === "closed") {
        sourceClosed();
    } else {
        uponFulfilment(reader.closed.promise, sourceClosed);
    }
    if (writableCloseQueuedOrInFlight(destination) || destination.state === "closed") {
        const closedError = typeError("The destination writable stream closed before all data could be piped");
        if (!preventCancel) {
            shutdownWithAction(() => readableCancel(source, closedError), true, closedError);
        } else {
            shutdown(true, closedError);
        }
    }
    markHandled(pipeLoop());
    return result.promise;
}

function readableTee(stream) {
    return stream.controller.kind === "bytes" ? readableByteTee(stream) : readableDefaultTee(stream);
}

function readableDefaultTee(stream) {
    const reader = acquireDefaultReader(stream);
    let reading = false;
    let readAgain = false;
    let canceled1 = false;
    let canceled2 = false;
    let reason1;
    let reason2;
    const cancelPromise = newPromise();
    const branches = [];
    const pull = () => {
        if (reading) {
            readAgain = true;
            return resolvedWith(undefined);
        }
        reading = true;
        defaultReaderRead(reader, {
            chunkSteps: (chunk) => queueMicro(() => {
                readAgain = false;
                if (!canceled1) {
                    defaultControllerEnqueue(branches[0].controller, chunk);
                }
                if (!canceled2) {
                    defaultControllerEnqueue(branches[1].controller, chunk);
                }
                reading = false;
                if (readAgain) {
                    pull();
                }
            }),
            closeSteps: () => {
                reading = false;
                if (!canceled1) {
                    defaultControllerClose(branches[0].controller);
                }
                if (!canceled2) {
                    defaultControllerClose(branches[1].controller);
                }
                if (!canceled1 || !canceled2) {
                    cancelPromise.resolve(undefined);
                }
            },
            errorSteps: () => {
                reading = false;
            },
        });
        return resolvedWith(undefined);
    };
    const cancel1 = (reason) => {
        canceled1 = true;
        reason1 = reason;
        if (canceled2) {
            cancelPromise.resolve(readableCancel(stream, [reason1, reason2]));
        }
        return cancelPromise.promise;
    };
    const cancel2 = (reason) => {
        canceled2 = true;
        reason2 = reason;
        if (canceled1) {
            cancelPromise.resolve(readableCancel(stream, [reason1, reason2]));
        }
        return cancelPromise.promise;
    };
    branches.push(createReadableStream(() => undefined, pull, cancel1));
    branches.push(createReadableStream(() => undefined, pull, cancel2));
    uponRejection(reader.closed.promise, (error) => {
        defaultControllerError(branches[0].controller, error);
        defaultControllerError(branches[1].controller, error);
        if (!canceled1 || !canceled2) {
            cancelPromise.resolve(undefined);
        }
    });
    return branches;
}

function readableFrom(asyncIterable) {
    const iterator = asyncIteratorOf(asyncIterable);
    const nextMethod = iterator.next;
    let stream;
    const pull = () => {
        let nextResult;
        try {
            nextResult = Reflect.apply(nextMethod, iterator, []);
        } catch (error) {
            return rejectedWith(error);
        }
        return transformPromise(resolvedWith(nextResult), (iterResult) => {
            if (!isObject(iterResult)) {
                throw typeError("The promise returned by the iterator.next() method must fulfill with an object");
            }
            if (iterResult.done) {
                defaultControllerClose(stream.controller);
            } else {
                defaultControllerEnqueue(stream.controller, iterResult.value);
            }
        });
    };
    const cancel = (reason) => {
        let returnMethod;
        try {
            returnMethod = iterator.return;
        } catch (error) {
            return rejectedWith(error);
        }
        if (returnMethod === undefined || returnMethod === null) {
            return resolvedWith(undefined);
        }
        let returnResult;
        try {
            returnResult = Reflect.apply(returnMethod, iterator, [reason]);
        } catch (error) {
            return rejectedWith(error);
        }
        return transformPromise(resolvedWith(returnResult), (iterResult) => {
            if (!isObject(iterResult)) {
                throw typeError("The promise returned by the iterator.return() method must fulfill with an object");
            }
        });
    };
    stream = createReadableStream(() => undefined, pull, cancel, 0);
    return publicReadable(stream);
}

function asyncIteratorOf(value) {
    if (!isObject(value)) {
        throw typeError("ReadableStream.from needs an async iterable or an iterable object");
    }
    const asyncMethod = value[Symbol.asyncIterator];
    if (asyncMethod !== undefined && asyncMethod !== null) {
        const iterator = Reflect.apply(asyncMethod, value, []);
        if (!isObject(iterator)) {
            throw typeError("The async iterator must be an object");
        }
        return iterator;
    }
    const syncMethod = value[Symbol.iterator];
    if (syncMethod === undefined || syncMethod === null) {
        throw typeError("ReadableStream.from needs an async iterable or an iterable");
    }
    const syncIterator = Reflect.apply(syncMethod, value, []);
    if (!isObject(syncIterator)) {
        throw typeError("The iterator must be an object");
    }
    const syncNext = syncIterator.next;
    const settle = (result) => {
        if (!isObject(result)) {
            throw typeError("The iterator result must be an object");
        }
        const done = Boolean(result.done);
        return transformPromise(resolvedWith(result.value), (resolved) => ({ value: resolved, done }));
    };
    return {
        next() {
            try {
                return settle(Reflect.apply(syncNext, syncIterator, []));
            } catch (error) {
                return rejectedWith(error);
            }
        },
        get return() {
            const syncReturn = syncIterator.return;
            if (syncReturn === undefined || syncReturn === null) {
                return undefined;
            }
            return (reason) => {
                try {
                    return settle(Reflect.apply(syncReturn, syncIterator, [reason]));
                } catch (error) {
                    return rejectedWith(error);
                }
            };
        },
    };
}

let asyncIteratorStateOf;

class ReadableStreamAsyncIterator {
    #state;

    constructor(token, state) {
        if (token !== INTERNAL) {
            throw typeError("Illegal constructor");
        }
        this.#state = state;
    }

    static {
        asyncIteratorStateOf = (value) => (isObject(value) && #state in value ? value.#state : undefined);
    }
}

const READABLE_STREAM_ASYNC_ITERATOR_PROTOTYPE = Object.create(ASYNC_ITERATOR_PROTOTYPE, {
    next: {
        value: function next() {
            const state = asyncIteratorStateOf(this);
            if (state === undefined) {
                return rejectedWith(typeError("Illegal invocation"));
            }
            const nextSteps = () => {
                if (state.isFinished) {
                    return resolvedWith({ value: undefined, done: true });
                }
                return transformPromise(asyncIteratorNextResult(state), (result) => {
                    state.ongoingPromise = undefined;
                    if (result.done) {
                        state.isFinished = true;
                    }
                    return result;
                }, (error) => {
                    state.ongoingPromise = undefined;
                    state.isFinished = true;
                    throw error;
                });
            };
            state.ongoingPromise = state.ongoingPromise === undefined ? nextSteps()
                : transformPromise(state.ongoingPromise, nextSteps, nextSteps);
            return state.ongoingPromise;
        },
        writable: true, enumerable: true, configurable: true,
    },
    return: {
        value: function returnMethod(value) {
            const state = asyncIteratorStateOf(this);
            if (state === undefined) {
                return rejectedWith(typeError("Illegal invocation"));
            }
            const returnSteps = () => {
                if (state.isFinished) {
                    return resolvedWith({ value, done: true });
                }
                state.isFinished = true;
                return transformPromise(asyncIteratorReturn(state, value), () => ({ value, done: true }));
            };
            state.ongoingPromise = state.ongoingPromise === undefined ? returnSteps()
                : transformPromise(state.ongoingPromise, returnSteps, returnSteps);
            return state.ongoingPromise;
        },
        writable: true, enumerable: true, configurable: true,
    },
    [Symbol.toStringTag]: { value: "ReadableStream AsyncIterator", configurable: true },
});
Reflect.defineProperty(READABLE_STREAM_ASYNC_ITERATOR_PROTOTYPE.return, "name", { value: "return" });

function readableAsyncIterator(stream, preventCancel) {
    const reader = acquireDefaultReader(stream);
    const iterator = new ReadableStreamAsyncIterator(INTERNAL, {
        reader, preventCancel, ongoingPromise: undefined, isFinished: false,
    });
    Reflect.setPrototypeOf(iterator, READABLE_STREAM_ASYNC_ITERATOR_PROTOTYPE);
    return iterator;
}

function asyncIteratorNextResult(state) {
    const reader = state.reader;
    if (reader.stream === undefined) {
        return rejectedWith(typeError("The iterator's reader has been released"));
    }
    const result = newPromise();
    defaultReaderRead(reader, {
        chunkSteps: (chunk) => result.resolve({ value: chunk, done: false }),
        closeSteps: () => {
            defaultReaderRelease(reader);
            result.resolve({ value: undefined, done: true });
        },
        errorSteps: (error) => {
            defaultReaderRelease(reader);
            result.reject(error);
        },
    });
    return result.promise;
}

function asyncIteratorReturn(state, value) {
    const reader = state.reader;
    if (reader.stream === undefined) {
        return resolvedWith(undefined);
    }
    if (!state.preventCancel) {
        const cancelled = readerGenericCancel(reader, value);
        defaultReaderRelease(reader);
        return cancelled;
    }
    defaultReaderRelease(reader);
    return resolvedWith(undefined);
}
