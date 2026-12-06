package org.ccg.mpp.simplejs.builtins.subtle;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class AesCipher {
    private static final int BLOCK = 16;
    private static final int MAX_COUNTER_BITS = 128;
    private static final List<Long> TAG_LENGTHS = List.of(32L, 64L, 96L, 104L, 112L, 120L, 128L);
    private static final int KW_BLOCK = 8;
    private static final int KW_MINIMUM = 16;

    private AesCipher() {
    }

    static byte[] crypt(boolean encrypt, AlgorithmParams params, CryptoKeyState key, byte[] data) {
        final var secret = new SecretKeySpec(key.getKey().getEncoded(), "AES");
        return switch (params.name()) {
            case AlgorithmParams.AES_GCM -> gcm(encrypt, params, secret, data);
            case AlgorithmParams.AES_CBC -> cbc(encrypt, params, secret, data);
            default -> ctr(params, secret, data);
        };
    }

    private static byte[] gcm(boolean encrypt, AlgorithmParams params, SecretKeySpec secret, byte[] data) {
        final var iv = params.bytes("iv");
        final var additional = params.optionalBytes("additionalData");
        final var tagLength = params.optionalUnsigned("tagLength");
        final var tagBits = tagLength == null ? MAX_COUNTER_BITS : tagLength;
        if (!TAG_LENGTHS.contains(tagBits)) {
            throw WebCryptoException.operation("AES-GCM tagLength must be one of " + TAG_LENGTHS);
        }
        if (iv.length == 0) {
            throw WebCryptoException.operation("AES-GCM needs a non-empty iv");
        }
        try {
            final var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, secret,
                    new GCMParameterSpec((int) tagBits, iv));
            if (additional != null) {
                cipher.updateAAD(additional);
            }
            return cipher.doFinal(data);
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation(encrypt
                    ? "AES-GCM encryption failed"
                    : "AES-GCM decryption failed: the data, key, iv or additionalData do not match");
        }
    }

    private static byte[] cbc(boolean encrypt, AlgorithmParams params, SecretKeySpec secret, byte[] data) {
        final var iv = params.bytes("iv");
        if (iv.length != BLOCK) {
            throw WebCryptoException.operation("AES-CBC needs a 16-byte iv");
        }
        try {
            final var cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, secret, new IvParameterSpec(iv));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation(encrypt
                    ? "AES-CBC encryption failed"
                    : "AES-CBC decryption failed: bad padding or the wrong key or iv");
        }
    }

    private static byte[] ctr(AlgorithmParams params, SecretKeySpec secret, byte[] data) {
        final var counter = params.bytes("counter");
        final var bits = params.unsigned("length");
        if (counter.length != BLOCK) {
            throw WebCryptoException.operation("AES-CTR needs a 16-byte counter");
        }
        if (bits == 0 || bits > MAX_COUNTER_BITS) {
            throw WebCryptoException.operation("AES-CTR length must be between 1 and 128");
        }
        final var blocks = (data.length + BLOCK - 1) / BLOCK;
        if (bits < Long.SIZE - 1 && blocks > 1L << bits) {
            throw WebCryptoException.operation("The data is too long for a " + bits + "-bit AES-CTR counter");
        }
        try {
            final var cipher = Cipher.getInstance("AES/ECB/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, secret);
            final var out = new byte[data.length];
            final var whole = new BigInteger(1, counter);
            final var modulus = BigInteger.ONE.shiftLeft((int) bits);
            final var fixedPart = whole.subtract(whole.mod(modulus));
            var low = whole.mod(modulus);
            for (var block = 0; block < blocks; block++) {
                final var stream = cipher.doFinal(Curves.fixed(fixedPart.add(low), BLOCK));
                final var offset = block * BLOCK;
                for (var index = 0; index < BLOCK && offset + index < data.length; index++) {
                    out[offset + index] = (byte) (data[offset + index] ^ stream[index]);
                }
                low = low.add(BigInteger.ONE).mod(modulus);
            }
            return out;
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation("AES-CTR failed");
        }
    }

    static byte[] keyWrap(boolean wrap, CryptoKeyState key, byte[] data) {
        if (wrap && (data.length % KW_BLOCK != 0 || data.length < KW_MINIMUM)) {
            throw WebCryptoException.operation("AES-KW wraps data of 16 bytes or more in multiples of 8 bytes");
        }
        try {
            final var cipher = Cipher.getInstance("AES/KW/NoPadding");
            cipher.init(wrap ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key.getKey().getEncoded(), "AES"));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation(
                    wrap ? "AES-KW wrapping failed" : "AES-KW unwrapping failed: the integrity check did not pass");
        }
    }
}
