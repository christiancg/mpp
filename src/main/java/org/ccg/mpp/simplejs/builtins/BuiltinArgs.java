package org.ccg.mpp.simplejs.builtins;

import java.util.List;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class BuiltinArgs {
    public static JsValue arg(List<JsValue> args, int index) {
        return index < args.size() ? args.get(index) : JsUndefined.getInstance();
    }

    public static List<JsValue> localeArgs(List<JsValue> args) {
        return List.of(arg(args, 0), arg(args, 1));
    }

    public static JsValue arg0(List<JsValue> args) {
        return args.isEmpty() ? JsUndefined.getInstance() : args.getFirst();
    }

    public static JsValue callback(List<JsValue> args) {
        final var fn = args.isEmpty() ? JsUndefined.getInstance() : args.getFirst();
        if (!InterpreterUtils.isCallable(fn)) {
            throw new TypeErrorException(JsCoercion.describe(fn) + " is not a function");
        }
        return fn;
    }

    public static String str(List<JsValue> args, int index, InterpreterOps ops) {
        return index < args.size() ? JsCoercion.toStr(args.get(index), ops) : "undefined";
    }

    private BuiltinArgs() {
    }
}
