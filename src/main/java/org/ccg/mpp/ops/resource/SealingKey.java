package org.ccg.mpp.ops.resource;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;
import javax.crypto.spec.SecretKeySpec;

public final class SealingKey {
    public static final int KEY_BYTES = 32;
    private static final int KEY_ID_BYTES = 4;
    private static final String ALGORITHM = "AES";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec spec;
    private final String keyId;

    private SealingKey(byte[] raw) {
        this.spec = new SecretKeySpec(raw, ALGORITHM);
        this.keyId = idOf(raw);
    }

    public static SealingKey of(byte[] raw) {
        if (raw.length != KEY_BYTES) {
            throw new IllegalArgumentException(
                    "a resource key holds " + KEY_BYTES + " bytes, this one holds " + raw.length);
        }
        return new SealingKey(raw);
    }

    public static byte[] randomBytes() {
        final var raw = new byte[KEY_BYTES];
        RANDOM.nextBytes(raw);
        return raw;
    }

    public static SealingKey generate() {
        return of(randomBytes());
    }

    private static String idOf(byte[] raw) {
        try {
            final var digest = MessageDigest.getInstance("SHA-256").digest(raw);
            return HexFormat.of().formatHex(digest, 0, KEY_ID_BYTES);
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    public String keyId() {
        return keyId;
    }

    SecretKeySpec spec() {
        return spec;
    }
}
