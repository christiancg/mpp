package org.ccg.mpp.simplejs.builtins.buffer;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class BufferBuiltins {
    public static final String NAME = "Buffer";
    public static final long MAX_LENGTH = JsArrayBuffer.MAX_BYTE_LENGTH;
    static final String UNKNOWN_ENCODING = "ERR_UNKNOWN_ENCODING";
    static final String BUFFER_OUT_OF_BOUNDS = "ERR_BUFFER_OUT_OF_BOUNDS";
    private static final int MAX_STRING_LENGTH = (1 << 29) - 24;
    private static final int POOL_SIZE = 8192;

    private BufferBuiltins() {
    }

    public record Bytes(byte[] array, int offset, int length) {
        public byte at(int index) {
            return array[offset + index];
        }

        public byte[] copy() {
            final var copy = new byte[length];
            System.arraycopy(array, offset, copy, 0, length);
            return copy;
        }
    }

    public static JsNativeFunction create(InterpreterOps ops, Intrinsics intrinsics) {
        final var ctor = new JsNativeFunction(NAME, (_, args, _) -> BufferStatics.construct(args, ops, intrinsics));
        ctor.setLength(2);
        BufferStatics.install(ctor, ops, intrinsics);
        final var species = new JsNativeFunction("get [Symbol.species]", (thisArg, _) -> thisArg);
        ctor.ownProperties().defineSymbolAccessor(JsSymbol.SPECIES, species, null);
        ctor.ownProperties().setSymbolFlags(JsSymbol.SPECIES, JsObject.PropertyFlags.TAG);
        if (intrinsics.typedArrayProto(JsTypedArray.Kind.UINT8).get("constructor") instanceof JsNativeFunction parent) {
            ctor.setOwnProto(parent);
        }
        return ctor;
    }

    public static void installPrototype(JsObject proto, InterpreterOps ops, Intrinsics intrinsics) {
        BufferInstance.install(proto, ops, intrinsics);
        BufferNumbers.install(proto, intrinsics);
        BufferSearch.install(proto, ops, intrinsics);
    }

    public static JsObject module(JsValue bufferConstructor, JsValue blobConstructor, Intrinsics intrinsics) {
        final var module = new JsObject();
        module.set(NAME, bufferConstructor);
        final var constants = new JsObject();
        constants.set("MAX_LENGTH", new JsNumber(MAX_LENGTH));
        constants.set("MAX_STRING_LENGTH", new JsNumber(MAX_STRING_LENGTH));
        module.set("constants", constants);
        module.set("kMaxLength", new JsNumber(MAX_LENGTH));
        module.set("kStringMaxLength", new JsNumber(MAX_STRING_LENGTH));
        module.set("transcode", unsupported("transcode", intrinsics));
        module.set("Blob", blobConstructor == null ? unsupported("Blob", intrinsics) : blobConstructor);
        return module;
    }

    static int poolSize() {
        return POOL_SIZE;
    }

    private static JsNativeFunction unsupported(String name, Intrinsics intrinsics) {
        return new JsNativeFunction(name, (_, _) -> {
            throw new JsThrowException(intrinsics.makeError("Error", "buffer." + name + " is not supported"));
        });
    }

    public static JsTypedArray wrap(byte[] bytes, InterpreterOps ops, Intrinsics intrinsics) {
        InterpreterOps.charge(ops, bytes.length);
        return adopt(bytes, ops, intrinsics);
    }

    public static JsTypedArray adopt(byte[] bytes, InterpreterOps ops, Intrinsics intrinsics) {
        return view(new JsArrayBuffer(bytes), 0, bytes.length, ops, intrinsics);
    }

    static JsTypedArray allocate(long length, InterpreterOps ops, Intrinsics intrinsics) {
        if (length < 0 || length > MAX_LENGTH) {
            throw NodeErrors.outOfRange(intrinsics, "size", ">= 0 && <= " + MAX_LENGTH, Long.toString(length));
        }
        JsArrayBuffer.checkAllocation(length);
        InterpreterOps.charge(ops, length);
        return view(new JsArrayBuffer((int) length), 0, (int) length, ops, intrinsics);
    }

    static JsTypedArray view(JsArrayBuffer buffer, int offset, int length, InterpreterOps ops, Intrinsics intrinsics) {
        final var view = new JsTypedArray(JsTypedArray.Kind.UINT8, buffer, offset, length).withOps(ops);
        view.setProto(intrinsics.proto(Proto.BUFFER));
        return view;
    }

    public static Bytes bytes(JsTypedArray typed) {
        return new Bytes(typed.getBuffer().getBytes(), typed.byteOffset(), typed.byteLength());
    }

    static boolean isUint8(JsValue value) {
        return value instanceof JsTypedArray typed
                && (typed.kind() == JsTypedArray.Kind.UINT8 || typed.kind() == JsTypedArray.Kind.UINT8CLAMPED);
    }

    static JsTypedArray requireUint8(JsValue value, String argument, Intrinsics intrinsics) {
        if (isUint8(value)) {
            return (JsTypedArray) value;
        }
        throw NodeErrors.invalidArgType(intrinsics, argument, "an instance of Buffer or Uint8Array", value);
    }

    static String encodingOf(JsValue value, Intrinsics intrinsics) {
        if (value instanceof JsUndefined) {
            return BufferEncodings.UTF8;
        }
        final var name = value instanceof JsString string ? string.getValue() : null;
        final var canonical = BufferEncodings.canonical(name);
        if (canonical == null) {
            throw NodeErrors.withCode(intrinsics, "TypeError", UNKNOWN_ENCODING,
                    "Unknown encoding: " + (name != null
                            ? name
                            : value instanceof JsSymbol symbol
                                    ? "Symbol(" + symbol.getDescription() + ")"
                                    : JsCoercion.describe(value)));
        }
        return canonical;
    }

    static String knownEncodingOrUtf8(JsValue value) {
        final var canonical = value instanceof JsString string ? BufferEncodings.canonical(string.getValue()) : null;
        return canonical == null ? BufferEncodings.UTF8 : canonical;
    }

    static String encodingOrUtf8(JsValue value, Intrinsics intrinsics) {
        if (!(value instanceof JsString string) || string.getValue().isEmpty()) {
            return BufferEncodings.UTF8;
        }
        return encodingOf(value, intrinsics);
    }

    static JsValue arg(List<JsValue> args, int index) {
        return index < args.size() ? args.get(index) : JsUndefined.getInstance();
    }
}
