function readableByteTee(stream) {
    let reader = acquireDefaultReader(stream);
    let reading = false;
    let readAgainForBranch1 = false;
    let readAgainForBranch2 = false;
    let canceled1 = false;
    let canceled2 = false;
    let reason1;
    let reason2;
    const branches = [];
    const cancelPromise = newPromise();

    const errorBoth = (error) => {
        byteControllerError(branches[0].controller, error);
        byteControllerError(branches[1].controller, error);
        cancelPromise.resolve(readableCancel(stream, error));
    };

    const forwardReaderError = (thisReader) => {
        uponRejection(thisReader.closed.promise, (error) => {
            if (thisReader !== reader) {
                return;
            }
            byteControllerError(branches[0].controller, error);
            byteControllerError(branches[1].controller, error);
            if (!canceled1 || !canceled2) {
                cancelPromise.resolve(undefined);
            }
        });
    };

    const pullAgain = () => {
        if (readAgainForBranch1) {
            pull1();
        } else if (readAgainForBranch2) {
            pull2();
        }
    };

    const pullWithDefaultReader = () => {
        if (reader.kind === "byob") {
            byobReaderRelease(reader);
            reader = acquireDefaultReader(stream);
            forwardReaderError(reader);
        }
        defaultReaderRead(reader, {
            chunkSteps: (chunk) => queueMicro(() => {
                readAgainForBranch1 = false;
                readAgainForBranch2 = false;
                let chunk2 = chunk;
                if (!canceled1 && !canceled2) {
                    try {
                        chunk2 = cloneAsUint8Array(chunk);
                    } catch (error) {
                        errorBoth(error);
                        return;
                    }
                }
                if (!canceled1) {
                    byteControllerEnqueue(branches[0].controller, chunk);
                }
                if (!canceled2) {
                    byteControllerEnqueue(branches[1].controller, chunk2);
                }
                reading = false;
                pullAgain();
            }),
            closeSteps: () => {
                reading = false;
                if (!canceled1) {
                    byteControllerClose(branches[0].controller);
                }
                if (!canceled2) {
                    byteControllerClose(branches[1].controller);
                }
                if (branches[0].controller.pendingPullIntos.length > 0) {
                    byteControllerRespond(branches[0].controller, 0);
                }
                if (branches[1].controller.pendingPullIntos.length > 0) {
                    byteControllerRespond(branches[1].controller, 0);
                }
                if (!canceled1 || !canceled2) {
                    cancelPromise.resolve(undefined);
                }
            },
            errorSteps: () => {
                reading = false;
            },
        });
    };

    const pullWithByobReader = (view, forBranch2) => {
        if (reader.kind === "default") {
            defaultReaderRelease(reader);
            reader = acquireByobReader(stream);
            forwardReaderError(reader);
        }
        const byobBranch = forBranch2 ? branches[1] : branches[0];
        const otherBranch = forBranch2 ? branches[0] : branches[1];
        byobReaderRead(reader, view, 1, {
            chunkSteps: (chunk) => queueMicro(() => {
                readAgainForBranch1 = false;
                readAgainForBranch2 = false;
                const byobCanceled = forBranch2 ? canceled2 : canceled1;
                const otherCanceled = forBranch2 ? canceled1 : canceled2;
                if (!otherCanceled) {
                    let cloned;
                    try {
                        cloned = cloneAsUint8Array(chunk);
                    } catch (error) {
                        errorBoth(error);
                        return;
                    }
                    if (!byobCanceled) {
                        byteControllerRespondWithNewView(byobBranch.controller, chunk);
                    }
                    byteControllerEnqueue(otherBranch.controller, cloned);
                } else if (!byobCanceled) {
                    byteControllerRespondWithNewView(byobBranch.controller, chunk);
                }
                reading = false;
                pullAgain();
            }),
            closeSteps: (chunk) => {
                reading = false;
                const byobCanceled = forBranch2 ? canceled2 : canceled1;
                const otherCanceled = forBranch2 ? canceled1 : canceled2;
                if (!byobCanceled) {
                    byteControllerClose(byobBranch.controller);
                }
                if (!otherCanceled) {
                    byteControllerClose(otherBranch.controller);
                }
                if (chunk !== undefined) {
                    if (!byobCanceled) {
                        byteControllerRespondWithNewView(byobBranch.controller, chunk);
                    }
                    if (!otherCanceled && otherBranch.controller.pendingPullIntos.length > 0) {
                        byteControllerRespond(otherBranch.controller, 0);
                    }
                }
                if (!byobCanceled || !otherCanceled) {
                    cancelPromise.resolve(undefined);
                }
            },
            errorSteps: () => {
                reading = false;
            },
        });
    };

    const pullBranch = (index) => {
        if (reading) {
            if (index === 0) {
                readAgainForBranch1 = true;
            } else {
                readAgainForBranch2 = true;
            }
            return resolvedWith(undefined);
        }
        reading = true;
        const request = byteControllerGetByobRequest(branches[index].controller);
        if (request === null) {
            pullWithDefaultReader();
        } else {
            pullWithByobReader(byobRequestRecordOf(request).view, index === 1);
        }
        return resolvedWith(undefined);
    };
    const pull1 = () => pullBranch(0);
    const pull2 = () => pullBranch(1);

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

    branches.push(createReadableByteStream(() => undefined, pull1, cancel1));
    branches.push(createReadableByteStream(() => undefined, pull2, cancel2));
    forwardReaderError(reader);
    return branches;
}
