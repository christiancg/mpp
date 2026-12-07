package org.ccg.mpp.simplejs.builtins.buffer;

import static org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins.arg;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class BufferStatics {
    private static final String LENGTH = "length";
    private static final String DATA = "data";
    private static final int BYTE_MASK = 0xFF;

    private BufferStatics() {
    }

    static void install(JsNativeFunction ctor, InterpreterOps ops, Intrinsics intrinsics) {
        define(ctor, "from", 3, args -> from(args, ops, intrinsics));
        define(ctor, "alloc", 3, args -> alloc(arg(args, 0), arg(args, 1), arg(args, 2), ops, intrinsics));
        define(ctor, "allocUnsafe", 1,
                args -> alloc(arg(args, 0), JsUndefined.getInstance(), JsUndefined.getInstance(), ops, intrinsics));
        define(ctor, "allocUnsafeSlow", 1,
                args -> alloc(arg(args, 0), JsUndefined.getInstance(), JsUndefined.getInstance(), ops, intrinsics));
        define(ctor, "concat", 2, args -> concat(arg(args, 0), arg(args, 1), ops, intrinsics));
        define(ctor, "byteLength", 2, args -> new JsNumber(byteLength(arg(args, 0), arg(args, 1), intrinsics)));
        define(ctor, "isBuffer", 1, args -> JsBoolean.of(isBuffer(arg(args, 0), intrinsics)));
        define(ctor, "isEncoding", 1, args -> JsBoolean
                .of(arg(args, 0) instanceof JsString name && BufferEncodings.canonical(name.getValue()) != null));
        define(ctor, "compare", 2,
                args -> new JsNumber(BufferInstance.compareBytes(
                        BufferBuiltins.bytes(BufferBuiltins.requireUint8(arg(args, 0), "buf1", intrinsics)),
                        BufferBuiltins.bytes(BufferBuiltins.requireUint8(arg(args, 1), "buf2", intrinsics)))));
        ctor.setProperty("poolSize", new JsNumber(BufferBuiltins.poolSize()));
    }

    private static void define(JsNativeFunction target, String name, int length,
            Function<List<JsValue>, JsValue> body) {
        final var function = new JsNativeFunction(name, (_, args) -> body.apply(args));
        function.setLength(length);
        target.setProperty(name, function);
    }

    static JsValue construct(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var first = arg(args, 0);
        if (first instanceof JsNumber) {
            return alloc(first, JsUndefined.getInstance(), JsUndefined.getInstance(), ops, intrinsics);
        }
        return from(args, ops, intrinsics);
    }

    static boolean isBuffer(JsValue value, Intrinsics intrinsics) {
        return value instanceof JsTypedArray typed && typed.getProto() == intrinsics.proto(Proto.BUFFER);
    }

    static JsTypedArray from(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var value = arg(args, 0);
        return switch (value) {
            case JsString text -> BufferBuiltins.wrap(
                    BufferEncodings.encode(text.getValue(), BufferBuiltins.encodingOrUtf8(arg(args, 1), intrinsics)),
                    ops, intrinsics);
            case JsArrayBuffer buffer -> overArrayBuffer(buffer, arg(args, 1), arg(args, 2), ops, intrinsics);
            case JsTypedArray typed -> BufferBuiltins.wrap(elementBytes(typed), ops, intrinsics);
            case JsArray array -> BufferBuiltins.wrap(arrayLikeBytes(array, ops), ops, intrinsics);
            case JsObject object when isSerializedBuffer(object, ops) ->
                from(List.of(ops.getMember(object, new JsString(DATA))), ops, intrinsics);
            case JsObject object when ops.getMember(object, new JsString(LENGTH)) instanceof JsNumber ->
                BufferBuiltins.wrap(arrayLikeBytes(object, ops), ops, intrinsics);
            default -> throw NodeErrors.invalidArgType(intrinsics, "first",
                    "of type string or an instance of Buffer, ArrayBuffer, or Array or an Array-like Object", value);
        };
    }

    private static boolean isSerializedBuffer(JsObject object, InterpreterOps ops) {
        return ops.getMember(object, new JsString("type")) instanceof JsString type
                && BufferBuiltins.NAME.equals(type.getValue())
                && ops.getMember(object, new JsString(DATA)) instanceof JsArray;
    }

    private static JsTypedArray overArrayBuffer(JsArrayBuffer buffer, JsValue offsetArg, JsValue lengthArg,
            InterpreterOps ops, Intrinsics intrinsics) {
        final var byteLength = buffer.byteLength();
        final var offset = offsetArg instanceof JsUndefined ? 0 : (long) JsCoercion.toNumber(offsetArg, ops);
        if (offset < 0 || offset > byteLength) {
            throw NodeErrors.withCode(intrinsics, "RangeError", BufferBuiltins.BUFFER_OUT_OF_BOUNDS,
                    "\"offset\" is outside of buffer bounds");
        }
        final var length = lengthArg instanceof JsUndefined
                ? byteLength - offset
                : (long) JsCoercion.toNumber(lengthArg, ops);
        if (length < 0 || offset + length > byteLength) {
            throw NodeErrors.withCode(intrinsics, "RangeError", BufferBuiltins.BUFFER_OUT_OF_BOUNDS,
                    "\"length\" is outside of buffer bounds");
        }
        return BufferBuiltins.view(buffer, (int) offset, (int) length, ops, intrinsics);
    }

    private static byte[] elementBytes(JsTypedArray typed) {
        if (BufferBuiltins.isUint8(typed)) {
            return BufferBuiltins.bytes(typed).copy();
        }
        final var bytes = new byte[typed.length()];
        for (var i = 0; i < bytes.length; i++) {
            bytes[i] = toByte(typed.getElement(i), null);
        }
        return bytes;
    }

    private static byte[] arrayLikeBytes(JsValue arrayLike, InterpreterOps ops) {
        final var length = (long) JsCoercion.toNumber(ops.getMember(arrayLike, new JsString(LENGTH)), ops);
        InterpreterOps.requireArrayLength(ops, length);
        final var bytes = new byte[(int) Math.max(0, length)];
        for (var i = 0; i < bytes.length; i++) {
            bytes[i] = toByte(ops.getMember(arrayLike, new JsNumber(i)), ops);
        }
        return bytes;
    }

    static byte toByte(JsValue value, InterpreterOps ops) {
        final var number = ops == null ? JsCoercion.toNumber(value) : JsCoercion.toNumber(value, ops);
        return Double.isFinite(number) ? (byte) ((long) number & BYTE_MASK) : 0;
    }

    static JsTypedArray alloc(JsValue size, JsValue fill, JsValue encoding, InterpreterOps ops, Intrinsics intrinsics) {
        if (!(size instanceof JsNumber number)) {
            throw NodeErrors.invalidArgType(intrinsics, "size", "of type number", size);
        }
        final var length = number.getValue();
        if (Double.isNaN(length) || length < 0 || length > BufferBuiltins.MAX_LENGTH) {
            throw NodeErrors.outOfRange(intrinsics, "size", ">= 0 && <= " + BufferBuiltins.MAX_LENGTH,
                    JsCoercion.describe(size));
        }
        final var buffer = BufferBuiltins.allocate((long) length, ops, intrinsics);
        if (!(fill instanceof JsUndefined) && !(fill instanceof JsNumber zero && zero.getValue() == 0)) {
            BufferInstance.fill(buffer, List.of(fill, JsUndefined.getInstance(), JsUndefined.getInstance(), encoding),
                    ops, intrinsics);
        }
        return buffer;
    }

    private static JsTypedArray concat(JsValue list, JsValue totalLength, InterpreterOps ops, Intrinsics intrinsics) {
        if (!(list instanceof JsArray array)) {
            throw NodeErrors.invalidArgType(intrinsics, "list", "an instance of Array", list);
        }
        final var parts = new ArrayList<BufferBuiltins.Bytes>();
        var sum = 0L;
        final var size = (int) JsCoercion.toNumber(ops.getMember(array, new JsString(LENGTH)), ops);
        for (var i = 0; i < size; i++) {
            final var part = BufferBuiltins
                    .bytes(BufferBuiltins.requireUint8(array.get(i), "list[" + i + "]", intrinsics));
            parts.add(part);
            sum += part.length();
        }
        final var length = totalLength instanceof JsUndefined ? sum : (long) JsCoercion.toNumber(totalLength, ops);
        final var result = BufferBuiltins.allocate(Math.max(0, length), ops, intrinsics);
        final var target = BufferBuiltins.bytes(result);
        var position = 0;
        for (final var part : parts) {
            if (position == target.length()) {
                break;
            }
            final var copied = Math.min(part.length(), target.length() - position);
            System.arraycopy(part.array(), part.offset(), target.array(), target.offset() + position, copied);
            position += copied;
        }
        return result;
    }

    private static long byteLength(JsValue value, JsValue encoding, Intrinsics intrinsics) {
        return switch (value) {
            case JsString text ->
                BufferEncodings.byteLength(text.getValue(), BufferBuiltins.knownEncodingOrUtf8(encoding));
            case JsTypedArray typed -> typed.byteLength();
            case JsArrayBuffer buffer -> buffer.byteLength();
            case JsDataView view -> view.byteLength();
            default -> throw NodeErrors.invalidArgType(intrinsics, "string",
                    "of type string or an instance of Buffer or ArrayBuffer", value);
        };
    }
}
