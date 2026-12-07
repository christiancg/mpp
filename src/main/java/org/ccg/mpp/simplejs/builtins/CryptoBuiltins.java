package org.ccg.mpp.simplejs.builtins;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class CryptoBuiltins {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_RANDOM_BYTES = 65_536;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private CryptoBuiltins() {
    }

    public static JsObject create(InterpreterOps ops, Intrinsics intrinsics, Supplier<JsObject> subtle) {
        final var crypto = new JsObject();
        crypto.defineValue("subtle", subtle.get());
        crypto.setFlags("subtle", JsObject.PropertyFlags.HIDDEN);
        Intrinsics.installMethod(crypto, "randomUUID",
                new JsNativeFunction("randomUUID", (_, _) -> new JsString(UUID.randomUUID().toString())));
        Intrinsics.installMethod(crypto, "getRandomValues",
                new JsNativeFunction("getRandomValues", (_, args) -> getRandomValues(arg(args, 0))));
        Intrinsics.installMethod(crypto, "hash",
                new JsNativeFunction("hash", (_, args) -> hash(args, ops, intrinsics)));
        Intrinsics.installMethod(crypto, "hmac",
                new JsNativeFunction("hmac", (_, args) -> CryptoMacs.hmac(args, ops, intrinsics)));
        Intrinsics.installMethod(crypto, "pbkdf2",
                new JsNativeFunction("pbkdf2", (_, args) -> CryptoMacs.pbkdf2(args, ops, intrinsics)));
        Intrinsics.installMethod(crypto, "sign",
                new JsNativeFunction("sign", (_, args) -> CryptoSignatures.sign(args, ops, intrinsics)));
        Intrinsics.installMethod(crypto, "verify",
                new JsNativeFunction("verify", (_, args) -> CryptoSignatures.verify(args, ops)));
        Intrinsics.installMethod(crypto, "timingSafeEqual",
                new JsNativeFunction("timingSafeEqual", (_, args) -> timingSafeEqual(arg(args, 0), arg(args, 1))));
        Intrinsics.installMethod(crypto, "encrypt",
                new JsNativeFunction("encrypt", (_, args) -> CryptoCiphers.encrypt(args, ops, intrinsics)));
        Intrinsics.installMethod(crypto, "decrypt",
                new JsNativeFunction("decrypt", (_, args) -> CryptoCiphers.decrypt(args, ops, intrinsics)));
        Intrinsics.installTag(crypto, "Crypto");
        return crypto;
    }

    private static JsValue getRandomValues(JsValue target) {
        if (!(target instanceof JsTypedArray typed) || isFloat(typed.kind())) {
            throw new TypeErrorException("crypto.getRandomValues expects an integer typed array");
        }
        if (typed.byteLength() > MAX_RANDOM_BYTES) {
            throw new RangeErrorException(
                    "crypto.getRandomValues cannot fill more than " + MAX_RANDOM_BYTES + " bytes at once");
        }
        final var bytes = new byte[typed.byteLength()];
        RANDOM.nextBytes(bytes);
        System.arraycopy(bytes, 0, typed.getBuffer().getBytes(), typed.byteOffset(), bytes.length);
        return typed;
    }

    private static JsValue timingSafeEqual(JsValue first, JsValue second) {
        final var a = binary(first);
        final var b = binary(second);
        if (a == null || b == null) {
            throw new TypeErrorException(
                    "crypto.timingSafeEqual expects two Buffers, TypedArrays, DataViews or ArrayBuffers");
        }
        if (a.length != b.length) {
            throw new RangeErrorException("crypto.timingSafeEqual: input buffers must have the same byte length");
        }
        return JsBoolean.of(MessageDigest.isEqual(a, b));
    }

    private static byte[] binary(JsValue value) {
        return switch (value) {
            case JsTypedArray typed -> bytesOf(typed, null);
            case JsDataView view -> Arrays.copyOfRange(view.getBuffer().getBytes(), view.byteOffset(),
                    view.byteOffset() + view.byteLength());
            case JsArrayBuffer buffer -> buffer.getBytes().clone();
            default -> null;
        };
    }

    private static boolean isFloat(JsTypedArray.Kind kind) {
        return kind == JsTypedArray.Kind.FLOAT16 || kind == JsTypedArray.Kind.FLOAT32
                || kind == JsTypedArray.Kind.FLOAT64;
    }

    private static JsValue hash(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var digest = digestFor(JsCoercion.toStr(arg(args, 0), ops));
        final var input = bytesOf(arg(args, 1), ops);
        InterpreterOps.paceWork(ops, input.length);
        return encode(digest.digest(input), arg(args, 2), ops, intrinsics);
    }

    static JsValue encode(byte[] bytes, JsValue requested, InterpreterOps ops, Intrinsics intrinsics) {
        final var encoding = requested instanceof JsUndefined ? "hex" : JsCoercion.toStr(requested, ops);
        return switch (encoding) {
            case "hex" -> new JsString(toHex(bytes));
            case "base64" -> new JsString(Base64.getEncoder().encodeToString(bytes));
            case "base64url" -> new JsString(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
            case "buffer" -> BufferBuiltins.wrap(bytes, ops, intrinsics);
            default -> throw new TypeErrorException(
                    "Unsupported encoding '" + encoding + "': expected hex, base64, base64url or buffer");
        };
    }

    private static MessageDigest digestFor(String algorithm) {
        final var normalized = switch (algorithm.toLowerCase(Locale.ROOT)) {
            case "sha-1", "sha1" -> "SHA-1";
            case "sha-256", "sha256" -> "SHA-256";
            case "sha-512", "sha512" -> "SHA-512";
            case "md5" -> "MD5";
            default -> throw new TypeErrorException("Unsupported algorithm '" + algorithm + "'");
        };
        try {
            return MessageDigest.getInstance(normalized);
        } catch (NoSuchAlgorithmException e) {
            throw new TypeErrorException("Unsupported algorithm '" + algorithm + "'");
        }
    }

    static byte[] bytesOf(JsValue data, InterpreterOps ops) {
        if (data instanceof JsTypedArray typed) {
            final var bytes = new byte[typed.byteLength()];
            System.arraycopy(typed.getBuffer().getBytes(), typed.byteOffset(), bytes, 0, bytes.length);
            return bytes;
        }
        return JsCoercion.toStr(data, ops).getBytes(StandardCharsets.UTF_8);
    }

    private static String toHex(byte[] bytes) {
        final var out = new StringBuilder(bytes.length * 2);
        for (final var b : bytes) {
            out.append(HEX[(b >> 4) & 0xF]).append(HEX[b & 0xF]);
        }
        return out.toString();
    }
}
