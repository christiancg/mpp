package org.ccg.mpp.unit.ops.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Base64;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.resource.SealingKey;
import org.ccg.mpp.ops.resource.SecretSealer;
import org.ccg.mpp.ops.resource.SecretUnsealException;
import org.junit.jupiter.api.Test;

public class SecretSealerTest {
    private static final String PROJECT = "shop";
    private static final String NAME = "stripeKey";
    private static final String PLAINTEXT = "\"sk_live_0123456789\"";
    private final SealingKey key = SealingKey.generate();

    private static String flipped(String base64) {
        final var bytes = Base64.getDecoder().decode(base64);
        bytes[0] ^= 1;
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static JsonObject withField(JsonObject sealed, String field, String value) {
        final var copy = sealed.deepCopy();
        copy.add(field, new JsonString(value));
        return copy;
    }

    @Test
    public void test_a_sealed_value_unseals_to_the_same_text() throws Exception {
        final var sealed = SecretSealer.seal(key, PROJECT, NAME, PLAINTEXT);

        assertEquals(key.keyId(), SecretSealer.keyIdOf(sealed));
        assertFalse(sealed.toString().contains("sk_live"), "the ciphertext never holds the plaintext");
        assertEquals(PLAINTEXT, SecretSealer.unseal(key, PROJECT, NAME, sealed));
    }

    @Test
    public void test_every_seal_uses_a_fresh_iv() {
        final var first = SecretSealer.seal(key, PROJECT, NAME, PLAINTEXT);
        final var second = SecretSealer.seal(key, PROJECT, NAME, PLAINTEXT);

        assertNotEquals(first.get("iv"), second.get("iv"));
        assertNotEquals(first.get("data"), second.get("data"));
    }

    @Test
    public void test_tampered_data_or_iv_does_not_unseal() {
        final var sealed = SecretSealer.seal(key, PROJECT, NAME, PLAINTEXT);
        final var data = sealed.get("data").asJsonString().getValue();
        final var iv = sealed.get("iv").asJsonString().getValue();

        assertThrows(SecretUnsealException.class,
                () -> SecretSealer.unseal(key, PROJECT, NAME, withField(sealed, "data", flipped(data))));
        assertThrows(SecretUnsealException.class,
                () -> SecretSealer.unseal(key, PROJECT, NAME, withField(sealed, "iv", flipped(iv))));
        assertThrows(SecretUnsealException.class,
                () -> SecretSealer.unseal(key, PROJECT, NAME, withField(sealed, "data", "not base64!")));
    }

    @Test
    public void test_a_body_copied_to_another_project_or_name_does_not_unseal() {
        final var sealed = SecretSealer.seal(key, PROJECT, NAME, PLAINTEXT);

        assertThrows(SecretUnsealException.class, () -> SecretSealer.unseal(key, "billing", NAME, sealed));
        assertThrows(SecretUnsealException.class, () -> SecretSealer.unseal(key, PROJECT, "otherKey", sealed));
    }

    @Test
    public void test_a_value_sealed_with_another_key_names_that_key() {
        final var other = SealingKey.generate();
        final var sealed = SecretSealer.seal(other, PROJECT, NAME, PLAINTEXT);

        final var refused = assertThrows(SecretUnsealException.class,
                () -> SecretSealer.unseal(key, PROJECT, NAME, sealed));

        assertTrue(refused.getMessage().contains("sealed with key " + other.keyId()), refused.getMessage());
    }

    @Test
    public void test_without_a_key_nothing_unseals() {
        final var sealed = SecretSealer.seal(key, PROJECT, NAME, PLAINTEXT);

        final var refused = assertThrows(SecretUnsealException.class,
                () -> SecretSealer.unseal(null, PROJECT, NAME, sealed));

        assertTrue(refused.getMessage().contains("no resource key"), refused.getMessage());
    }

    @Test
    public void test_the_key_id_is_the_first_eight_hex_digits_of_the_key_hash() {
        final var raw = new byte[SealingKey.KEY_BYTES];

        assertEquals("66687aad", SealingKey.of(raw).keyId());
        assertEquals(8, key.keyId().length());
        assertThrows(IllegalArgumentException.class, () -> SealingKey.of(new byte[16]));
    }
}
