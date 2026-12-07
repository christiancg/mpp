package org.ccg.mpp.simplejs.builtins.fs;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class FsCallbacks {
    private FsCallbacks() {
    }

    static JsNativeFunction wrap(String name, FsOperation operation, EventLoop eventLoop, InterpreterOps ops,
            Intrinsics intrinsics) {
        return new JsNativeFunction(name, (_, args) -> {
            final var callback = args.isEmpty() ? JsUndefined.getInstance() : args.getLast();
            if (!InterpreterUtils.isCallable(callback)) {
                throw NodeErrors.invalidArgType(intrinsics, "cb", "of type function", callback);
            }
            final List<JsValue> outcome = settle(operation, args.subList(0, args.size() - 1));
            eventLoop.setTimer(() -> ops.call(callback, JsUndefined.getInstance(), outcome), 0, false);
            return JsUndefined.getInstance();
        });
    }

    private static List<JsValue> settle(FsOperation operation, List<JsValue> args) {
        try {
            return List.of(JsNull.getInstance(), operation.apply(args));
        } catch (JsThrowException failure) {
            if (isArgumentError(failure.getValue())) {
                throw failure;
            }
            return List.of(failure.getValue());
        }
    }

    private static boolean isArgumentError(JsValue error) {
        return error instanceof JsObject object && object.get("code") instanceof JsString code
                && code.getValue().startsWith("ERR_");
    }
}
