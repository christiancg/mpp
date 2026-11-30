package org.ccg.mpp.simplejs.builtins.buffer;

import static org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins.arg;

import java.util.List;
import java.util.function.BiFunction;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class BufferInstance {
    private static final int CONTINUATION_MASK = 0xC0;
    private static final int CONTINUATION_BITS = 0x80;
    private static final int BYTE_MASK = 0xFF;
    private static final double MAX_SAFE_INTEGER = 9007199254740991d;

    private BufferInstance() {
    }

    @FunctionalInterface
    private interface Method {
        JsValue apply(JsTypedArray receiver, List<JsValue> args);
    }

    static void install(JsObject proto, InterpreterOps ops, Intrinsics intrinsics) {
        final BiFunction<JsTypedArray, List<JsValue>, JsValue> toString = (receiver,
                args) -> new JsString(text(receiver, args, ops, intrinsics));
        define(proto, "toString", 3, toString::apply, intrinsics);
        define(proto, "toLocaleString", 3, toString::apply, intrinsics);
        define(proto, "toJSON", 0, (receiver, _) -> json(receiver, ops), intrinsics);
        define(proto, "equals", 1,
                (receiver,
                        args) -> JsBoolean.of(compareBytes(BufferBuiltins.bytes(receiver),
                                BufferBuiltins.bytes(
                                        BufferBuiltins.requireUint8(arg(args, 0), "otherBuffer", intrinsics))) == 0),
                intrinsics);
        define(proto, "compare", 5, (receiver, args) -> new JsNumber(compare(receiver, args, intrinsics)), intrinsics);
        define(proto, "subarray", 2, (receiver, args) -> subarray(receiver, args, ops, intrinsics), intrinsics);
        define(proto, "slice", 2, (receiver, args) -> subarray(receiver, args, ops, intrinsics), intrinsics);
        define(proto, "copy", 4, (receiver, args) -> new JsNumber(copy(receiver, args, intrinsics)), intrinsics);
        define(proto, "fill", 4, (receiver, args) -> fill(receiver, args, ops, intrinsics), intrinsics);
        define(proto, "write", 4, (receiver, args) -> new JsNumber(write(receiver, args, intrinsics)), intrinsics);
    }

    private static void define(JsObject proto, String name, int length, Method method, Intrinsics intrinsics) {
        final var function = new JsNativeFunction(name,
                (thisArg, args) -> method.apply(BufferBuiltins.requireUint8(thisArg, "this", intrinsics), args));
        function.setLength(length);
        proto.defineValue(name, function);
        proto.setFlags(name, JsObject.PropertyFlags.HIDDEN);
    }

    static String text(JsTypedArray receiver, List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var bytes = BufferBuiltins.bytes(receiver);
        final var length = bytes.length();
        final var encoding = BufferBuiltins.encodingOf(arg(args, 0), intrinsics);
        final var startArg = arg(args, 1);
        final var endArg = arg(args, 2);
        final var start = startArg instanceof JsUndefined ? 0 : truncated(startArg, ops);
        if (start >= length) {
            return "";
        }
        final var end = endArg instanceof JsUndefined ? length : Math.min(truncated(endArg, ops), length);
        final var from = (int) Math.max(0, start);
        if (end <= from) {
            return "";
        }
        final var decoded = BufferEncodings.decode(bytes.array(), bytes.offset() + from, bytes.offset() + (int) end,
                encoding);
        InterpreterOps.chargeChars(ops, decoded.length());
        return decoded;
    }

    private static long truncated(JsValue value, InterpreterOps ops) {
        final var number = JsCoercion.toNumber(value, ops);
        if (Double.isNaN(number)) {
            return 0;
        }
        return (long) Math.clamp(number, -MAX_SAFE_INTEGER, MAX_SAFE_INTEGER);
    }

    private static JsObject json(JsTypedArray receiver, InterpreterOps ops) {
        final var bytes = BufferBuiltins.bytes(receiver);
        InterpreterOps.chargeElements(ops, bytes.length());
        final var data = new JsArray();
        for (var i = 0; i < bytes.length(); i++) {
            data.push(new JsNumber(bytes.at(i) & BYTE_MASK));
        }
        final var result = new JsObject();
        result.set("type", new JsString(BufferBuiltins.NAME));
        result.set("data", data);
        return result;
    }

    static int compareBytes(BufferBuiltins.Bytes left, BufferBuiltins.Bytes right) {
        final var length = Math.min(left.length(), right.length());
        for (var i = 0; i < length; i++) {
            final var difference = (left.at(i) & BYTE_MASK) - (right.at(i) & BYTE_MASK);
            if (difference != 0) {
                return difference < 0 ? -1 : 1;
            }
        }
        return Integer.compare(left.length(), right.length());
    }

    private static int compare(JsTypedArray receiver, List<JsValue> args, Intrinsics intrinsics) {
        final var target = BufferBuiltins.bytes(BufferBuiltins.requireUint8(arg(args, 0), "target", intrinsics));
        final var source = BufferBuiltins.bytes(receiver);
        final var targetStart = offsetOr(arg(args, 1), "targetStart", BufferBuiltins.MAX_LENGTH, 0, intrinsics);
        final var targetEnd = offsetOr(arg(args, 2), "targetEnd", target.length(), target.length(), intrinsics);
        final var sourceStart = offsetOr(arg(args, 3), "sourceStart", BufferBuiltins.MAX_LENGTH, 0, intrinsics);
        final var sourceEnd = offsetOr(arg(args, 4), "sourceEnd", source.length(), source.length(), intrinsics);
        if (sourceStart >= sourceEnd) {
            return targetStart >= targetEnd ? 0 : -1;
        }
        if (targetStart >= targetEnd) {
            return 1;
        }
        return compareBytes(
                new BufferBuiltins.Bytes(source.array(), source.offset() + (int) sourceStart,
                        (int) (Math.min(sourceEnd, source.length()) - sourceStart)),
                new BufferBuiltins.Bytes(target.array(), target.offset() + (int) targetStart,
                        (int) (Math.min(targetEnd, target.length()) - targetStart)));
    }

    static long offsetOr(JsValue value, String name, long max, long fallback, Intrinsics intrinsics) {
        return value instanceof JsUndefined ? fallback : validateOffset(value, name, 0, max, intrinsics);
    }

    static long validateOffset(JsValue value, String name, long min, long max, Intrinsics intrinsics) {
        if (!(value instanceof JsNumber number)) {
            throw NodeErrors.invalidArgType(intrinsics, name, "of type number", value);
        }
        final var offset = number.getValue();
        if (offset != Math.floor(offset) || Double.isInfinite(offset)) {
            throw NodeErrors.outOfRange(intrinsics, name, "an integer", JsCoercion.describe(value));
        }
        if (offset < min || offset > max) {
            throw NodeErrors.outOfRange(intrinsics, name, ">= " + min + " && <= " + max, JsCoercion.describe(value));
        }
        return (long) offset;
    }

    private static JsTypedArray subarray(JsTypedArray receiver, List<JsValue> args, InterpreterOps ops,
            Intrinsics intrinsics) {
        final var length = receiver.length();
        final var start = adjustOffset(arg(args, 0), length, ops);
        final var end = arg(args, 1) instanceof JsUndefined ? length : adjustOffset(arg(args, 1), length, ops);
        return BufferBuiltins.view(receiver.getBuffer(), receiver.byteOffset() + start, Math.max(0, end - start), ops,
                intrinsics);
    }

    private static int adjustOffset(JsValue value, int length, InterpreterOps ops) {
        final var offset = value instanceof JsUndefined ? 0 : JsCoercion.toNumber(value, ops);
        if (Double.isNaN(offset) || offset == 0) {
            return 0;
        }
        final var truncated = offset < 0 ? Math.ceil(offset) : Math.floor(offset);
        if (truncated < 0) {
            return (int) Math.max(0, truncated + length);
        }
        return (int) Math.min(truncated, length);
    }

    private static int copy(JsTypedArray receiver, List<JsValue> args, Intrinsics intrinsics) {
        final var target = BufferBuiltins.bytes(BufferBuiltins.requireUint8(arg(args, 0), "target", intrinsics));
        final var source = BufferBuiltins.bytes(receiver);
        final var targetStart = integerOr(arg(args, 1), 0);
        if (targetStart < 0) {
            throw NodeErrors.outOfRange(intrinsics, "targetStart", ">= 0", Long.toString(targetStart));
        }
        final var sourceStart = integerOr(arg(args, 2), 0);
        if (sourceStart < 0 || sourceStart > source.length()) {
            throw NodeErrors.outOfRange(intrinsics, "sourceStart", ">= 0 && <= " + source.length(),
                    Long.toString(sourceStart));
        }
        var sourceEnd = integerOr(arg(args, 3), source.length());
        if (sourceEnd < 0) {
            throw NodeErrors.outOfRange(intrinsics, "sourceEnd", ">= 0", Long.toString(sourceEnd));
        }
        if (targetStart >= target.length() || sourceStart >= sourceEnd) {
            return 0;
        }
        sourceEnd = Math.min(sourceEnd, Math.min(source.length(), sourceStart + target.length() - targetStart));
        final var copied = (int) (sourceEnd - sourceStart);
        System.arraycopy(source.array(), source.offset() + (int) sourceStart, target.array(),
                target.offset() + (int) targetStart, copied);
        return copied;
    }

    private static long integerOr(JsValue value, long fallback) {
        if (value instanceof JsUndefined) {
            return fallback;
        }
        final var number = JsCoercion.toNumber(value);
        if (Double.isNaN(number) || Math.abs(number) > MAX_SAFE_INTEGER) {
            return fallback;
        }
        return (long) Math.floor(number);
    }

    static JsTypedArray fill(JsTypedArray receiver, List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var bytes = BufferBuiltins.bytes(receiver);
        var value = arg(args, 0);
        var offsetArg = arg(args, 1);
        var endArg = arg(args, 2);
        var encodingArg = arg(args, 3);
        if (value instanceof JsString && offsetArg instanceof JsString) {
            encodingArg = offsetArg;
            offsetArg = JsUndefined.getInstance();
            endArg = JsUndefined.getInstance();
        } else if (value instanceof JsString && endArg instanceof JsString) {
            encodingArg = endArg;
            endArg = JsUndefined.getInstance();
        }
        final var offset = offsetOr(offsetArg, "offset", BufferBuiltins.MAX_LENGTH, 0, intrinsics);
        final var end = offsetOr(endArg, "end", bytes.length(), bytes.length(), intrinsics);
        if (offset >= end) {
            return receiver;
        }
        if (end > bytes.length()) {
            throw NodeErrors.withCode(intrinsics, "RangeError", BufferBuiltins.BUFFER_OUT_OF_BOUNDS,
                    "Attempt to access memory outside buffer bounds");
        }
        final var pattern = fillPattern(value, encodingArg, ops, intrinsics);
        for (var i = (int) offset; i < end; i++) {
            bytes.array()[bytes.offset() + i] = pattern[(int) ((i - offset) % pattern.length)];
        }
        return receiver;
    }

    private static byte[] fillPattern(JsValue value, JsValue encodingArg, InterpreterOps ops, Intrinsics intrinsics) {
        if (value instanceof JsString text) {
            final var encoding = BufferBuiltins.encodingOf(encodingArg, intrinsics);
            if (text.getValue().isEmpty()) {
                return new byte[]{0};
            }
            final var pattern = BufferEncodings.encode(text.getValue(), encoding);
            if (pattern.length == 0) {
                throw NodeErrors.withCode(intrinsics, "TypeError", NodeErrors.INVALID_ARG_VALUE,
                        "The argument 'value' is invalid. Received '" + text.getValue() + "'");
            }
            return pattern;
        }
        if (BufferBuiltins.isUint8(value)) {
            final var pattern = BufferBuiltins.bytes((JsTypedArray) value).copy();
            if (pattern.length == 0) {
                throw NodeErrors.withCode(intrinsics, "TypeError", NodeErrors.INVALID_ARG_VALUE,
                        "The argument 'value' is invalid. Received an empty buffer");
            }
            return pattern;
        }
        return new byte[]{BufferStatics.toByte(value, ops)};
    }

    private static int write(JsTypedArray receiver, List<JsValue> args, Intrinsics intrinsics) {
        final var text = NodeErrors.requireString(intrinsics, arg(args, 0), "string");
        final var bytes = BufferBuiltins.bytes(receiver);
        var offsetArg = arg(args, 1);
        var lengthArg = arg(args, 2);
        var encodingArg = arg(args, 3);
        if (offsetArg instanceof JsString && lengthArg instanceof JsUndefined) {
            encodingArg = offsetArg;
            offsetArg = JsUndefined.getInstance();
        } else if (lengthArg instanceof JsString) {
            encodingArg = lengthArg;
            lengthArg = JsUndefined.getInstance();
        }
        final var offset = offsetOr(offsetArg, "offset", bytes.length(), 0, intrinsics);
        final var remaining = bytes.length() - offset;
        final var length = Math.min(remaining, offsetOr(lengthArg, "length", bytes.length(), remaining, intrinsics));
        final var encoding = BufferBuiltins.encodingOf(encodingArg, intrinsics);
        final var encoded = BufferEncodings.encode(text, encoding);
        final var written = writableLength(encoded, (int) length, encoding);
        System.arraycopy(encoded, 0, bytes.array(), bytes.offset() + (int) offset, written);
        return written;
    }

    private static int writableLength(byte[] encoded, int room, String encoding) {
        if (encoded.length <= room) {
            return encoded.length;
        }
        var length = room;
        if (BufferEncodings.UTF8.equals(encoding)) {
            while (length > 0 && (encoded[length] & CONTINUATION_MASK) == CONTINUATION_BITS) {
                length--;
            }
        } else if (BufferEncodings.UTF16LE.equals(encoding)) {
            length -= length % 2;
        }
        return length;
    }
}
