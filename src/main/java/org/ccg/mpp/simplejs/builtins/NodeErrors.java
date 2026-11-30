package org.ccg.mpp.simplejs.builtins;

import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class NodeErrors {
    public static final String INVALID_ARG_TYPE = "ERR_INVALID_ARG_TYPE";
    public static final String INVALID_ARG_VALUE = "ERR_INVALID_ARG_VALUE";
    public static final String OUT_OF_RANGE = "ERR_OUT_OF_RANGE";
    private static final String OBJECT = "object";
    private static final int RECEIVED_PREVIEW_CHARS = 25;

    private NodeErrors() {
    }

    public static JsThrowException withCode(Intrinsics intrinsics, String name, String code, String message) {
        final var error = intrinsics == null
                ? ErrorBuiltins.makeError(name, message)
                : intrinsics.makeError(name, message);
        error.set("code", new JsString(code));
        return new JsThrowException(error);
    }

    public static JsThrowException invalidArgType(Intrinsics intrinsics, String argument, String expected,
            JsValue received) {
        return withCode(intrinsics, "TypeError", INVALID_ARG_TYPE,
                "The \"" + argument + "\" argument must be " + expected + ". " + received(received));
    }

    public static JsThrowException outOfRange(Intrinsics intrinsics, String argument, String range, String received) {
        return withCode(intrinsics, "RangeError", OUT_OF_RANGE,
                "The value of \"" + argument + "\" is out of range. It must be " + range + ". Received " + received);
    }

    public static String requireString(Intrinsics intrinsics, JsValue value, String argument) {
        if (value instanceof JsString string) {
            return string.getValue();
        }
        throw invalidArgType(intrinsics, argument, "of type string", value);
    }

    static String received(JsValue value) {
        if (value instanceof JsUndefined) {
            return "Received undefined";
        }
        if (value instanceof JsNull) {
            return "Received null";
        }
        final var type = JsCoercion.typeOf(value);
        if ("function".equals(type)) {
            return "Received function";
        }
        if (OBJECT.equals(type)) {
            return "Received an instance of " + (value instanceof JsArray ? "Array" : "Object");
        }
        final var text = JsCoercion.describe(value);
        final var preview = text.length() > RECEIVED_PREVIEW_CHARS
                ? text.substring(0, RECEIVED_PREVIEW_CHARS) + "..."
                : text;
        return "Received type " + type + " (" + ("string".equals(type) ? "'" + preview + "'" : preview) + ")";
    }
}
