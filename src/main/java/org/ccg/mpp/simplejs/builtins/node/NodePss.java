package org.ccg.mpp.simplejs.builtins.node;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;

final class NodePss {
    static final int UNKNOWN = -1;
    private static final int TRAILER = 0xBC;

    private NodePss() {
    }

    static int saltLength(RSAPublicKey key, byte[] signature, String hash) {
        try {
            final var digest = MessageDigest.getInstance(hash);
            final var hashBytes = digest.getDigestLength();
            final var emBits = key.getModulus().bitLength() - 1;
            final var emLength = (emBits + 7) / 8;
            final var value = new BigInteger(1, signature);
            if (value.compareTo(key.getModulus()) >= 0) {
                return UNKNOWN;
            }
            final var em = fixed(value.modPow(key.getPublicExponent(), key.getModulus()), emLength);
            if (em == null || emLength < hashBytes + 2 || (em[emLength - 1] & 0xFF) != TRAILER) {
                return UNKNOWN;
            }
            final var dbLength = emLength - hashBytes - 1;
            final var h = Arrays.copyOfRange(em, dbLength, dbLength + hashBytes);
            final var db = mgf1(digest, h, dbLength);
            for (var index = 0; index < dbLength; index++) {
                db[index] ^= em[index];
            }
            db[0] &= (byte) (0xFF >>> (8 * emLength - emBits));
            var separator = 0;
            while (separator < dbLength && db[separator] == 0) {
                separator++;
            }
            return separator < dbLength && db[separator] == 1 ? dbLength - separator - 1 : UNKNOWN;
        } catch (GeneralSecurityException unavailable) {
            return UNKNOWN;
        }
    }

    private static byte[] fixed(BigInteger value, int length) {
        final var bytes = value.toByteArray();
        if (bytes.length == length) {
            return bytes;
        }
        if (bytes.length == length + 1 && bytes[0] == 0) {
            return Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        if (bytes.length > length) {
            return null;
        }
        final var out = new byte[length];
        System.arraycopy(bytes, 0, out, length - bytes.length, bytes.length);
        return out;
    }

    private static byte[] mgf1(MessageDigest digest, byte[] seed, int length) {
        final var out = new byte[length];
        var offset = 0;
        for (var counter = 0; offset < length; counter++) {
            digest.reset();
            digest.update(seed);
            digest.update(new byte[]{(byte) (counter >>> 24), (byte) (counter >>> 16), (byte) (counter >>> 8),
                    (byte) counter});
            final var block = digest.digest();
            final var take = Math.min(block.length, length - offset);
            System.arraycopy(block, 0, out, offset, take);
            offset += take;
        }
        return out;
    }
}
