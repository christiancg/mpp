package org.ccg.mpp.simplejs.builtins.fs;

import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsPromise;

final class FsPromises {
    private FsPromises() {
    }

    static JsNativeFunction wrap(String name, FsOperation operation, EventLoop eventLoop, Intrinsics intrinsics) {
        return new JsNativeFunction(name, (_, args) -> {
            final var promise = new JsPromise(eventLoop);
            try {
                promise.resolve(operation.apply(args));
            } catch (JsThrowException | TypeErrorException | RangeErrorException failure) {
                promise.reject(InterpreterUtils.toErrorValue(failure, intrinsics));
            }
            return promise;
        });
    }
}
