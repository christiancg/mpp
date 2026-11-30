package org.ccg.mpp.simplejs.builtins.fs;

import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.builtins.buffer.BufferEncodings;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsValue;

public final class FsEncodings {
    public static final String BUFFER = "buffer";

    private FsEncodings() {
    }

    public static String canonical(JsValue value, Intrinsics intrinsics) {
        if (value instanceof JsNull) {
            return null;
        }
        final var name = value instanceof JsString string ? string.getValue() : null;
        if (BUFFER.equals(name)) {
            return null;
        }
        final var canonical = BufferEncodings.canonical(name);
        if (canonical == null) {
            throw NodeErrors.withCode(intrinsics, "TypeError", NodeErrors.INVALID_ARG_VALUE,
                    "The argument 'encoding' is invalid encoding. Received '" + JsCoercion.describe(value) + "'");
        }
        return canonical;
    }

    public static String decode(byte[] bytes, String encoding) {
        return BufferEncodings.decode(bytes, 0, bytes.length, encoding);
    }

    public static byte[] dataBytes(JsValue data, String encoding, Intrinsics intrinsics) {
        return switch (data) {
            case JsString text ->
                BufferEncodings.encode(text.getValue(), encoding == null ? BufferEncodings.UTF8 : encoding);
            case JsTypedArray typed -> BufferBuiltins.bytes(typed).copy();
            case JsDataView view -> viewBytes(view.getBuffer(), view.byteOffset(), view.byteLength());
            default -> throw NodeErrors.invalidArgType(intrinsics, "data",
                    "of type string or an instance of Buffer, TypedArray, or DataView", data);
        };
    }

    private static byte[] viewBytes(JsArrayBuffer buffer, int offset, int length) {
        final var bytes = new byte[length];
        System.arraycopy(buffer.getBytes(), offset, bytes, 0, length);
        return bytes;
    }
}
