package org.ccg.mpp.simplejs.builtins;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class CryptoCiphers {
    private static final Set<Integer> TAG_LENGTHS = Set.of(96, 104, 112, 120, 128);
    private static final int DEFAULT_TAG_LENGTH = 128;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private CryptoCiphers() {
    }

    private record Options(byte[] iv, byte[] additionalData, int tagLength, JsValue encoding) {
    }

    static JsValue encrypt(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var key = key(arg(args, 0), arg(args, 1), "encrypt", ops);
        final var data = CryptoBuiltins.bytesOf(arg(args, 2), ops);
        final var options = options(arg(args, 3), "encrypt", ops);
        InterpreterOps.paceWork(ops, data.length);
        try {
            final var cipher = cipher(Cipher.ENCRYPT_MODE, key, options);
            final var encoding = options.encoding() instanceof JsUndefined
                    ? new JsString("buffer")
                    : options.encoding();
            return CryptoBuiltins.encode(cipher.doFinal(data), encoding, ops, intrinsics);
        } catch (GeneralSecurityException refused) {
            throw new TypeErrorException("crypto.encrypt: " + refused.getMessage());
        }
    }

    static JsValue decrypt(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var key = key(arg(args, 0), arg(args, 1), "decrypt", ops);
        final var options = options(arg(args, 3), "decrypt", ops);
        final var data = ciphertext(arg(args, 2), options.encoding(), ops);
        InterpreterOps.paceWork(ops, data.length);
        try {
            final var cipher = cipher(Cipher.DECRYPT_MODE, key, options);
            return CryptoBuiltins.encode(cipher.doFinal(data), new JsString("buffer"), ops, intrinsics);
        } catch (AEADBadTagException forged) {
            throw new JsThrowException(intrinsics.makeError("Error",
                    "crypto.decrypt: authentication failed (wrong key, iv, additional data or a changed ciphertext)"));
        } catch (GeneralSecurityException refused) {
            throw new TypeErrorException("crypto.decrypt: " + refused.getMessage());
        }
    }

    private static Cipher cipher(int mode, SecretKeySpec key, Options options) throws GeneralSecurityException {
        final var cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(mode, key, new GCMParameterSpec(options.tagLength(), options.iv()));
        if (options.additionalData() != null) {
            cipher.updateAAD(options.additionalData());
        }
        return cipher;
    }

    private static SecretKeySpec key(JsValue algorithm, JsValue key, String function, InterpreterOps ops) {
        final var name = JsCoercion.toStr(algorithm, ops).toLowerCase(Locale.ROOT);
        final var bytes = switch (name) {
            case "aes-128-gcm" -> 16;
            case "aes-192-gcm" -> 24;
            case "aes-256-gcm" -> 32;
            default -> throw new TypeErrorException("crypto." + function + ": unsupported algorithm '"
                    + JsCoercion.toStr(algorithm, ops) + "': expected aes-128-gcm, aes-192-gcm or aes-256-gcm");
        };
        final var material = CryptoBuiltins.bytesOf(key, ops);
        if (material.length != bytes) {
            throw new RangeErrorException("crypto." + function + ": " + name + " needs a " + bytes + "-byte key, not "
                    + material.length + " bytes");
        }
        return new SecretKeySpec(material, "AES");
    }

    private static Options options(JsValue value, String function, InterpreterOps ops) {
        if (!(value instanceof JsObject options)) {
            throw new TypeErrorException("crypto." + function + ": the options must be an object with an iv");
        }
        final var iv = bytes(ops.getMember(options, new JsString("iv")));
        if (iv == null || iv.length == 0) {
            throw new TypeErrorException(
                    "crypto." + function + ": iv must be a non-empty Uint8Array, ArrayBuffer or DataView");
        }
        final var aadValue = ops.getMember(options, new JsString("additionalData"));
        final var aad = aadValue instanceof JsUndefined ? null : CryptoBuiltins.bytesOf(aadValue, ops);
        final var tagValue = ops.getMember(options, new JsString("tagLength"));
        final var tagLength = tagValue instanceof JsUndefined
                ? DEFAULT_TAG_LENGTH
                : (int) JsCoercion.toNumber(tagValue, ops);
        if (!TAG_LENGTHS.contains(tagLength)
                || !(tagValue instanceof JsUndefined) && JsCoercion.toNumber(tagValue, ops) != tagLength) {
            throw new RangeErrorException("crypto." + function + ": tagLength must be 96, 104, 112, 120 or 128 bits");
        }
        return new Options(iv, aad, tagLength, ops.getMember(options, new JsString("encoding")));
    }

    private static byte[] bytes(JsValue value) {
        return switch (value) {
            case JsTypedArray typed -> CryptoBuiltins.bytesOf(typed, null);
            case JsDataView view -> copy(view.getBuffer().getBytes(), view.byteOffset(), view.byteLength());
            case JsArrayBuffer buffer -> buffer.getBytes().clone();
            default -> null;
        };
    }

    private static byte[] copy(byte[] source, int offset, int length) {
        final var out = new byte[length];
        System.arraycopy(source, offset, out, 0, length);
        return out;
    }

    private static byte[] ciphertext(JsValue data, JsValue encoding, InterpreterOps ops) {
        final var binary = bytes(data);
        if (binary != null) {
            return binary;
        }
        if (encoding instanceof JsUndefined) {
            throw new TypeErrorException("crypto.decrypt: pass the ciphertext as a Buffer, or give its encoding");
        }
        final var text = JsCoercion.toStr(data, ops);
        final var name = JsCoercion.toStr(encoding, ops);
        try {
            return switch (name) {
                case "hex" -> HexFormat.of().parseHex(text);
                case "base64" -> Base64.getDecoder().decode(text);
                case "base64url" -> Base64.getUrlDecoder().decode(text);
                default -> throw new TypeErrorException(
                        "Unsupported encoding '" + name + "': expected hex, base64 or base64url");
            };
        } catch (IllegalArgumentException undecodable) {
            throw new TypeErrorException("crypto.decrypt: the ciphertext is not valid " + name);
        }
    }
}
