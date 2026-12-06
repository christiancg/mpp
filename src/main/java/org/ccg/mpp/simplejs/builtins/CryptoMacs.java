package org.ccg.mpp.simplejs.builtins;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsValue;

public final class CryptoMacs {
    static final long MAX_ITERATIONS = 10_000_000L;
    static final long MAX_KEY_LENGTH = 1024L;

    private CryptoMacs() {
    }

    static JsValue hmac(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var mac = macFor(JsCoercion.toStr(arg(args, 0), ops), CryptoBuiltins.bytesOf(arg(args, 1), ops));
        final var data = CryptoBuiltins.bytesOf(arg(args, 2), ops);
        InterpreterOps.paceWork(ops, data.length);
        return CryptoBuiltins.encode(mac.doFinal(data), arg(args, 3), ops, intrinsics);
    }

    static JsValue pbkdf2(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var algorithm = JsCoercion.toStr(arg(args, 0), ops);
        final var password = CryptoBuiltins.bytesOf(arg(args, 1), ops);
        final var salt = CryptoBuiltins.bytesOf(arg(args, 2), ops);
        final var iterations = bounded("iterations", JsCoercion.toNumber(arg(args, 3), ops), MAX_ITERATIONS);
        final var keyLength = bounded("keyLength", JsCoercion.toNumber(arg(args, 4), ops), MAX_KEY_LENGTH);
        final var mac = macFor(algorithm, password);
        return CryptoBuiltins.encode(derive(mac, salt, iterations, keyLength, ops), arg(args, 5), ops, intrinsics);
    }

    public static byte[] pbkdf2Bytes(String macName, byte[] password, byte[] salt, int iterations, int length,
            InterpreterOps ops) {
        try {
            final var mac = Mac.getInstance(macName);
            mac.init(new SecretKeySpec(zeroPaddedEquivalentOf(password), macName));
            return derive(mac, salt, iterations, length, ops);
        } catch (GeneralSecurityException unsupported) {
            throw new TypeErrorException("Unsupported PBKDF2 hash " + macName);
        }
    }

    private static byte[] derive(Mac mac, byte[] salt, int iterations, int keyLength, InterpreterOps ops) {
        final var blockLength = mac.getMacLength();
        final var key = new byte[keyLength];
        var block = 1;
        for (var offset = 0; offset < keyLength; offset += blockLength) {
            final var accumulated = firstRound(mac, salt, block++);
            var round = accumulated.clone();
            for (var i = 1; i < iterations; i++) {
                InterpreterOps.pace(ops, i);
                round = mac.doFinal(round);
                for (var b = 0; b < blockLength; b++) {
                    accumulated[b] ^= round[b];
                }
            }
            System.arraycopy(accumulated, 0, key, offset, Math.min(blockLength, keyLength - offset));
        }
        return key;
    }

    private static byte[] firstRound(Mac mac, byte[] salt, int block) {
        mac.update(salt);
        mac.update(new byte[]{(byte) (block >>> 24), (byte) (block >>> 16), (byte) (block >>> 8), (byte) block});
        return mac.doFinal();
    }

    private static int bounded(String name, double value, long max) {
        if (!(value >= 1 && value <= max && value == Math.rint(value))) {
            throw new RangeErrorException("crypto.pbkdf2 " + name + " must be an integer from 1 to " + max);
        }
        return (int) value;
    }

    private static byte[] zeroPaddedEquivalentOf(byte[] key) {
        return key.length == 0 ? new byte[1] : key;
    }

    private static Mac macFor(String algorithm, byte[] key) {
        final var name = switch (algorithm.toLowerCase(Locale.ROOT)) {
            case "sha-1", "sha1" -> "HmacSHA1";
            case "sha-256", "sha256" -> "HmacSHA256";
            case "sha-512", "sha512" -> "HmacSHA512";
            case "md5" -> "HmacMD5";
            default -> throw new TypeErrorException("Unsupported algorithm '" + algorithm + "'");
        };
        try {
            final var mac = Mac.getInstance(name);
            mac.init(new SecretKeySpec(zeroPaddedEquivalentOf(key), name));
            return mac;
        } catch (GeneralSecurityException unsupported) {
            throw new TypeErrorException("Unsupported algorithm '" + algorithm + "'");
        }
    }
}
