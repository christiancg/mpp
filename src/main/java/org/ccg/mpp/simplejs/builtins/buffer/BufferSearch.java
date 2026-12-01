package org.ccg.mpp.simplejs.builtins.buffer;

import static org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins.arg;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class BufferSearch {
    private BufferSearch() {
    }

    static void install(JsObject proto, InterpreterOps ops, Intrinsics intrinsics) {
        define(proto, "indexOf", (receiver, args) -> new JsNumber(search(receiver, args, true, ops, intrinsics)),
                intrinsics);
        define(proto, "lastIndexOf", (receiver, args) -> new JsNumber(search(receiver, args, false, ops, intrinsics)),
                intrinsics);
        define(proto, "includes", (receiver, args) -> JsBoolean.of(search(receiver, args, true, ops, intrinsics) != -1),
                intrinsics);
    }

    @FunctionalInterface
    private interface Body {
        JsValue apply(JsTypedArray receiver, List<JsValue> args);
    }

    private static void define(JsObject proto, String name, Body body, Intrinsics intrinsics) {
        final var function = new JsNativeFunction(name,
                (thisArg, args) -> body.apply(BufferBuiltins.requireUint8(thisArg, "this", intrinsics), args));
        function.setLength(3);
        proto.defineValue(name, function);
        proto.setFlags(name, JsObject.PropertyFlags.HIDDEN);
    }

    static int search(JsTypedArray receiver, List<JsValue> args, boolean forward, InterpreterOps ops,
            Intrinsics intrinsics) {
        final var haystack = BufferBuiltins.bytes(receiver);
        var offsetArg = arg(args, 1);
        var encodingArg = arg(args, 2);
        if (offsetArg instanceof JsString) {
            encodingArg = offsetArg;
            offsetArg = JsUndefined.getInstance();
        }
        final var needle = needle(arg(args, 0), encodingArg, intrinsics);
        final var length = haystack.length();
        var offset = offsetArg instanceof JsUndefined ? Double.NaN : JsCoercion.toNumber(offsetArg, ops);
        if (Double.isNaN(offset)) {
            offset = forward ? 0 : length;
        }
        var start = (long) Math.clamp(offset, Integer.MIN_VALUE, Integer.MAX_VALUE);
        if (start < 0) {
            start += length;
        }
        if (forward) {
            return indexOf(haystack, needle, Math.max(0, start));
        }
        return start < 0 ? -1 : lastIndexOf(haystack, needle, Math.min(start, length));
    }

    private static byte[] needle(JsValue value, JsValue encodingArg, Intrinsics intrinsics) {
        if (value instanceof JsString text) {
            return BufferEncodings.encode(text.getValue(), BufferBuiltins.encodingOf(encodingArg, intrinsics));
        }
        if (value instanceof JsNumber) {
            return new byte[]{BufferStatics.toByte(value, null)};
        }
        if (BufferBuiltins.isUint8(value)) {
            return BufferBuiltins.bytes((JsTypedArray) value).copy();
        }
        throw NodeErrors.invalidArgType(intrinsics, "value",
                "one of type number or string or an instance of Buffer or Uint8Array", value);
    }

    private static int indexOf(BufferBuiltins.Bytes haystack, byte[] needle, long from) {
        if (needle.length == 0) {
            return (int) Math.min(from, haystack.length());
        }
        for (var i = (int) from; i <= haystack.length() - needle.length; i++) {
            if (matchesAt(haystack, needle, i)) {
                return i;
            }
        }
        return -1;
    }

    private static int lastIndexOf(BufferBuiltins.Bytes haystack, byte[] needle, long from) {
        if (needle.length == 0) {
            return (int) from;
        }
        for (var i = (int) Math.min(from, haystack.length() - (long) needle.length); i >= 0; i--) {
            if (matchesAt(haystack, needle, i)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean matchesAt(BufferBuiltins.Bytes haystack, byte[] needle, int position) {
        for (var j = 0; j < needle.length; j++) {
            if (haystack.at(position + j) != needle[j]) {
                return false;
            }
        }
        return true;
    }
}
