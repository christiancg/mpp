package org.ccg.mpp.simplejs.builtins.buffer;

import static org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins.arg;

import java.math.BigInteger;
import java.util.List;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class BufferNumbers {
    private static final int BYTE_BITS = 8;
    private static final int BYTE_MASK = 0xFF;
    private static final int LONG_BITS = 64;
    private static final int INT32_WIDTH = 4;
    private static final int FLOAT_WIDTH = 4;
    private static final long INT32_MASK = 0xFFFFFFFFL;
    private static final int DOUBLE_WIDTH = 8;
    private static final int BIGINT_WIDTH = 8;
    private static final int MAX_VARIABLE_WIDTH = 6;
    private static final String OFFSET = "offset";
    private static final String VALUE = "value";
    private static final String BYTE_LENGTH = "byteLength";
    private static final String UINT = "UInt";
    private static final String UINT_ALIAS = "Uint";
    private static final BigInteger UNSIGNED_64_LIMIT = BigInteger.ONE.shiftLeft(LONG_BITS);
    private static final BigInteger SIGNED_64_LIMIT = BigInteger.ONE.shiftLeft(LONG_BITS - 1);

    private BufferNumbers() {
    }

    private enum Kind {
        UNSIGNED, SIGNED, FLOAT, BIG_UNSIGNED, BIG_SIGNED
    }

    private record Spec(String suffix, int width, Kind kind, boolean littleEndian) {
    }

    private record Region(BufferBuiltins.Bytes bytes, int offset, int width, boolean littleEndian) {
        long unsigned() {
            var value = 0L;
            for (var i = 0; i < width; i++) {
                final var index = littleEndian ? width - 1 - i : i;
                value = value << BYTE_BITS | bytes.at(offset + index) & BYTE_MASK;
            }
            return value;
        }

        long signed() {
            final var shift = LONG_BITS - width * BYTE_BITS;
            return unsigned() << shift >> shift;
        }

        void put(long value) {
            for (var i = 0; i < width; i++) {
                final var index = littleEndian ? i : width - 1 - i;
                bytes.array()[bytes.offset() + offset + index] = (byte) (value >>> (i * BYTE_BITS));
            }
        }
    }

    static void install(JsObject proto, Intrinsics intrinsics) {
        fixed(proto, new Spec("UInt8", 1, Kind.UNSIGNED, true), intrinsics);
        fixed(proto, new Spec("Int8", 1, Kind.SIGNED, true), intrinsics);
        for (final var endian : List.of("LE", "BE")) {
            final var little = "LE".equals(endian);
            fixed(proto, new Spec("UInt16" + endian, 2, Kind.UNSIGNED, little), intrinsics);
            fixed(proto, new Spec("Int16" + endian, 2, Kind.SIGNED, little), intrinsics);
            fixed(proto, new Spec("UInt32" + endian, INT32_WIDTH, Kind.UNSIGNED, little), intrinsics);
            fixed(proto, new Spec("Int32" + endian, INT32_WIDTH, Kind.SIGNED, little), intrinsics);
            fixed(proto, new Spec("Float" + endian, FLOAT_WIDTH, Kind.FLOAT, little), intrinsics);
            fixed(proto, new Spec("Double" + endian, DOUBLE_WIDTH, Kind.FLOAT, little), intrinsics);
            fixed(proto, new Spec("BigUInt64" + endian, BIGINT_WIDTH, Kind.BIG_UNSIGNED, little), intrinsics);
            fixed(proto, new Spec("BigInt64" + endian, BIGINT_WIDTH, Kind.BIG_SIGNED, little), intrinsics);
            variable(proto, new Spec("UInt" + endian, 0, Kind.UNSIGNED, little), intrinsics);
            variable(proto, new Spec("Int" + endian, 0, Kind.SIGNED, little), intrinsics);
        }
    }

    private static void fixed(JsObject proto, Spec spec, Intrinsics intrinsics) {
        define(proto, "read", spec, 1,
                (receiver, args) -> read(region(receiver, arg(args, 0), spec.width(), spec.littleEndian(), intrinsics),
                        spec.kind()),
                intrinsics);
        define(proto, "write", spec, 2, (receiver, args) -> {
            final var region = region(receiver, arg(args, 1), spec.width(), spec.littleEndian(), intrinsics);
            write(region, arg(args, 0), spec.kind(), intrinsics);
            return new JsNumber(region.offset() + spec.width());
        }, intrinsics);
    }

    private static void variable(JsObject proto, Spec spec, Intrinsics intrinsics) {
        define(proto, "read", spec, 2, (receiver, args) -> {
            final var width = byteLength(arg(args, 1), intrinsics);
            return read(region(receiver, arg(args, 0), width, spec.littleEndian(), intrinsics), spec.kind());
        }, intrinsics);
        define(proto, "write", spec, 3, (receiver, args) -> {
            final var width = byteLength(arg(args, 2), intrinsics);
            final var region = region(receiver, arg(args, 1), width, spec.littleEndian(), intrinsics);
            write(region, arg(args, 0), spec.kind(), intrinsics);
            return new JsNumber(region.offset() + width);
        }, intrinsics);
    }

    @FunctionalInterface
    private interface Body {
        JsValue apply(JsTypedArray receiver, List<JsValue> args);
    }

    private static void define(JsObject proto, String verb, Spec spec, int length, Body body, Intrinsics intrinsics) {
        final var name = verb + spec.suffix();
        final var function = new JsNativeFunction(name,
                (thisArg, args) -> body.apply(BufferBuiltins.requireUint8(thisArg, "this", intrinsics), args));
        function.setLength(length);
        install(proto, name, function);
        if (spec.suffix().contains(UINT)) {
            install(proto, verb + spec.suffix().replace(UINT, UINT_ALIAS), function);
        }
    }

    private static void install(JsObject proto, String name, JsNativeFunction function) {
        proto.defineValue(name, function);
        proto.setFlags(name, JsObject.PropertyFlags.HIDDEN);
    }

    private static int byteLength(JsValue value, Intrinsics intrinsics) {
        return (int) BufferInstance.validateOffset(value, BYTE_LENGTH, 1, MAX_VARIABLE_WIDTH, intrinsics);
    }

    private static Region region(JsTypedArray receiver, JsValue offsetArg, int width, boolean littleEndian,
            Intrinsics intrinsics) {
        final var bytes = BufferBuiltins.bytes(receiver);
        final var last = bytes.length() - width;
        final double offset;
        if (offsetArg instanceof JsUndefined) {
            offset = 0;
        } else if (offsetArg instanceof JsNumber number) {
            offset = number.getValue();
        } else {
            throw NodeErrors.invalidArgType(intrinsics, OFFSET, "of type number", offsetArg);
        }
        if (offset != Math.floor(offset) || Double.isInfinite(offset)) {
            throw NodeErrors.outOfRange(intrinsics, OFFSET, "an integer", JsCoercion.describe(offsetArg));
        }
        if (last < 0) {
            throw NodeErrors.withCode(intrinsics, "RangeError", BufferBuiltins.BUFFER_OUT_OF_BOUNDS,
                    "Attempt to access memory outside buffer bounds");
        }
        if (offset < 0 || offset > last) {
            throw NodeErrors.outOfRange(intrinsics, OFFSET, ">= 0 and <= " + last, JsCoercion.describe(offsetArg));
        }
        return new Region(bytes, (int) offset, width, littleEndian);
    }

    private static JsValue read(Region region, Kind kind) {
        return switch (kind) {
            case UNSIGNED -> new JsNumber(region.unsigned());
            case SIGNED -> new JsNumber(region.signed());
            case FLOAT -> new JsNumber(region.width() == FLOAT_WIDTH
                    ? Float.intBitsToFloat((int) region.unsigned())
                    : Double.longBitsToDouble(region.unsigned()));
            case BIG_UNSIGNED -> new JsBigInt(new BigInteger(Long.toUnsignedString(region.unsigned())));
            case BIG_SIGNED -> new JsBigInt(BigInteger.valueOf(region.unsigned()));
        };
    }

    private static void write(Region region, JsValue value, Kind kind, Intrinsics intrinsics) {
        region.put(switch (kind) {
            case UNSIGNED, SIGNED -> integer(value, region.width(), kind == Kind.SIGNED, intrinsics);
            case FLOAT -> floatBits(JsCoercion.toNumber(value), region.width());
            case BIG_UNSIGNED, BIG_SIGNED -> bigInteger(value, kind == Kind.BIG_SIGNED, intrinsics);
        });
    }

    private static long floatBits(double number, int width) {
        return width == FLOAT_WIDTH
                ? Float.floatToRawIntBits((float) number) & INT32_MASK
                : Double.doubleToRawLongBits(number);
    }

    private static long integer(JsValue value, int width, boolean signed, Intrinsics intrinsics) {
        final var number = JsCoercion.toNumber(value);
        final var bits = width * BYTE_BITS;
        final var min = signed ? -Math.pow(2, bits - 1d) : 0;
        final var max = signed ? Math.pow(2, bits - 1d) - 1 : Math.pow(2, bits) - 1;
        if (number < min || number > max) {
            throw NodeErrors.outOfRange(intrinsics, VALUE, ">= " + (long) min + " and <= " + (long) max,
                    JsCoercion.describe(new JsNumber(number)));
        }
        return Double.isNaN(number) ? 0 : (long) number;
    }

    private static long bigInteger(JsValue value, boolean signed, Intrinsics intrinsics) {
        if (!(value instanceof JsBigInt big)) {
            throw NodeErrors.invalidArgType(intrinsics, VALUE, "of type bigint", value);
        }
        final var number = big.getValue();
        final var min = signed ? SIGNED_64_LIMIT.negate() : BigInteger.ZERO;
        final var limit = signed ? SIGNED_64_LIMIT : UNSIGNED_64_LIMIT;
        if (number.compareTo(min) < 0 || number.compareTo(limit) >= 0) {
            throw NodeErrors.outOfRange(intrinsics, VALUE,
                    signed ? ">= -(2n ** 63n) and < 2n ** 63n" : ">= 0n and < 2n ** 64n", number + "n");
        }
        return number.longValue();
    }
}
