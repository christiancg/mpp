package org.ccg.mpp.simplejs.internal.debug;

import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.ReferenceErrorException;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

record ErrorDescription(String name, String message) {
    private static final String GENERIC_NAME = "Error";

    static ErrorDescription of(RuntimeException failure) {
        return switch (failure) {
            case JsThrowException thrown -> ofValue(thrown.getValue());
            case TypeErrorException error -> new ErrorDescription("TypeError", error.getMessage());
            case ReferenceErrorException error -> new ErrorDescription("ReferenceError", error.getMessage());
            case RangeErrorException error -> new ErrorDescription("RangeError", error.getMessage());
            case SyntaxErrorException error -> new ErrorDescription("SyntaxError", error.getMessage());
            case SimpleJsRuntimeException error -> new ErrorDescription(GENERIC_NAME, error.getMessage());
            default -> new ErrorDescription("SyntaxError", failure.getMessage());
        };
    }

    static ErrorDescription ofValue(JsValue value) {
        if (value instanceof JsObject object) {
            return new ErrorDescription(dataProperty(object, "name", GENERIC_NAME),
                    dataProperty(object, "message", ""));
        }
        return new ErrorDescription(GENERIC_NAME, JsCoercion.describe(value));
    }

    private static String dataProperty(JsObject object, String key, String fallback) {
        var current = object;
        while (current != null) {
            if (current.has(key) && current.get(key) instanceof JsString text) {
                return text.getValue();
            }
            current = current.getProto() instanceof JsObject proto ? proto : null;
        }
        return fallback;
    }
}
