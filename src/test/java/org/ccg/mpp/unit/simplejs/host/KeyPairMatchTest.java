package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.security.spec.RSAKeyGenParameterSpec;
import org.ccg.mpp.simplejs.host.KeyPairMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class KeyPairMatchTest {

    private static KeyPair generate(String algorithm) throws GeneralSecurityException {
        return KeyPairGenerator.getInstance(algorithm).generateKeyPair();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RSA", "EC", "Ed25519", "Ed448", "RSASSA-PSS"})
    public void test_a_key_matches_its_own_public_key_and_no_other(String algorithm) throws GeneralSecurityException {
        final var pair = generate(algorithm);
        final var other = generate(algorithm);
        assertTrue(KeyPairMatch.matches(pair.getPrivate(), pair.getPublic()));
        assertFalse(KeyPairMatch.matches(pair.getPrivate(), other.getPublic()));
    }

    @Test
    public void test_a_pss_key_with_its_own_parameters_is_checked_with_them() throws GeneralSecurityException {
        final var generator = KeyPairGenerator.getInstance("RSASSA-PSS");
        final var parameters = new PSSParameterSpec("SHA-512", "MGF1", MGF1ParameterSpec.SHA512, 64,
                PSSParameterSpec.TRAILER_FIELD_BC);
        generator.initialize(new RSAKeyGenParameterSpec(2048, BigInteger.valueOf(65_537), parameters));
        final var pair = generator.generateKeyPair();
        assertTrue(KeyPairMatch.matches(pair.getPrivate(), pair.getPublic()));
    }

    @Test
    public void test_keys_of_different_algorithms_never_match() throws GeneralSecurityException {
        assertFalse(KeyPairMatch.matches(generate("EC").getPrivate(), generate("RSA").getPublic()));
        assertFalse(KeyPairMatch.matches(generate("RSA").getPrivate(), generate("RSASSA-PSS").getPublic()));
    }
}
