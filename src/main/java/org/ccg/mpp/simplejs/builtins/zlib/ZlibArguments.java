package org.ccg.mpp.simplejs.builtins.zlib;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class ZlibArguments {
    private static final int MIN_LEVEL = -1;
    private static final int MAX_LEVEL = 9;
    private static final double MAX_UNSIGNED_32 = 0xFFFF_FFFFL;

    private ZlibArguments() {
    }

    static byte[] bytes(JsValue data, InterpreterOps ops) {
        return switch (data) {
            case JsString _ -> JsCoercion.toStr(data, ops).getBytes(StandardCharsets.UTF_8);
            case JsTypedArray typed -> copy(typed.getBuffer(), typed.byteOffset(), typed.byteLength());
            case JsDataView view -> copy(view.getBuffer(), view.byteOffset(), view.byteLength());
            case JsArrayBuffer buffer -> copy(buffer, 0, buffer.byteLength());
            default -> throw new TypeErrorException(
                    "zlib: the data must be a string, a Buffer, a TypedArray, a DataView or an ArrayBuffer");
        };
    }

    static int level(JsValue options, InterpreterOps ops) {
        final var level = option(options, "level", ops);
        return level == null ? MIN_LEVEL : (int) integer(level, "level", MIN_LEVEL, MAX_LEVEL);
    }

    static long maxOutputLength(JsValue options, InterpreterOps ops) {
        final var limit = option(options, "maxOutputLength", ops);
        return limit == null
                ? BufferBuiltins.MAX_LENGTH
                : (long) integer(limit, "maxOutputLength", 1, BufferBuiltins.MAX_LENGTH);
    }

    static long unsigned32(JsValue value) {
        return (long) integer(value, "value", 0, MAX_UNSIGNED_32);
    }

    private static JsValue option(JsValue options, String name, InterpreterOps ops) {
        if (options instanceof JsUndefined) {
            return null;
        }
        if (!(options instanceof JsObject object)) {
            throw new TypeErrorException("zlib: the options must be an object");
        }
        final var value = ops.getMember(object, new JsString(name));
        return value instanceof JsUndefined ? null : value;
    }

    private static double integer(JsValue value, String name, double min, double max) {
        if (!(value instanceof JsNumber number) || number.getValue() != Math.rint(number.getValue())
                || number.getValue() < min || number.getValue() > max) {
            throw new RangeErrorException(
                    "zlib: " + name + " must be an integer from " + (long) min + " to " + (long) max);
        }
        return number.getValue();
    }

    private static byte[] copy(JsArrayBuffer buffer, int offset, int length) {
        if (buffer.isDetached()) {
            throw new TypeErrorException("zlib: the data's ArrayBuffer is detached");
        }
        return Arrays.copyOfRange(buffer.getBytes(), offset, offset + length);
    }
}
