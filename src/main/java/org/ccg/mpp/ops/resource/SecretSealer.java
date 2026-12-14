package org.ccg.mpp.ops.resource;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public final class SecretSealer {
    public static final String KEY_ID_FIELD = "keyId";
    private static final String IV_FIELD = "iv";
    private static final String DATA_FIELD = "data";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private SecretSealer() {
    }

    public static JsonObject seal(SealingKey key, String projectName, String name, String plaintext) {
        final var iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        try {
            final var cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key.spec(), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(associatedData(projectName, name));
            final var data = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            final var sealed = new JsonObject();
            sealed.add(KEY_ID_FIELD, new JsonString(key.keyId()));
            sealed.add(IV_FIELD, new JsonString(Base64.getEncoder().encodeToString(iv)));
            sealed.add(DATA_FIELD, new JsonString(Base64.getEncoder().encodeToString(data)));
            return sealed;
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("AES-256-GCM is not available on this JVM", unavailable);
        }
    }

    public static String unseal(SealingKey key, String projectName, String name, JsonObject sealed)
            throws SecretUnsealException {
        if (key == null) {
            throw new SecretUnsealException("no resource key is loaded");
        }
        final var keyId = textOf(sealed, KEY_ID_FIELD);
        if (!key.keyId().equals(keyId)) {
            throw new SecretUnsealException("sealed with key " + keyId + ", the loaded key is " + key.keyId());
        }
        try {
            final var iv = Base64.getDecoder().decode(textOf(sealed, IV_FIELD));
            final var data = Base64.getDecoder().decode(textOf(sealed, DATA_FIELD));
            final var cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key.spec(), new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(associatedData(projectName, name));
            return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException tampered) {
            throw new SecretUnsealException("its sealed value does not authenticate under key " + keyId);
        }
    }

    public static String keyIdOf(JsonObject sealed) {
        return textOf(sealed, KEY_ID_FIELD);
    }

    private static byte[] associatedData(String projectName, String name) {
        return (projectName + "|" + name).getBytes(StandardCharsets.UTF_8);
    }

    private static String textOf(JsonObject sealed, String field) {
        final var value = sealed == null ? null : sealed.get(field);
        return value != null && value.isJsonString() ? value.asJsonString().getValue() : "";
    }
}
