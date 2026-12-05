package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.util.Objects;
import org.ccg.mpp.simplejs.host.PemPrivateKey;
import org.junit.jupiter.api.Test;

public class PemPrivateKeyTest {

    private static String fixture(String name) throws IOException {
        try (InputStream in = Objects
                .requireNonNull(PemPrivateKeyTest.class.getResourceAsStream("/simplejs/tls/" + name))) {
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII);
        }
    }

    @Test
    public void test_a_pkcs1_rsa_key_reads_as_the_same_key_as_its_pkcs8_form() throws Exception {
        final var pkcs1 = PemPrivateKey.parse(fixture("rsa-pkcs1.pem"));
        final var pkcs8 = PemPrivateKey.parse(fixture("rsa-pkcs8.pem"));
        assertEquals("RSA", pkcs1.getAlgorithm());
        assertArrayEquals(pkcs8.getEncoded(), pkcs1.getEncoded());
    }

    @Test
    public void test_a_sec1_ec_key_after_its_parameters_block_reads_as_the_same_key_as_its_pkcs8_form()
            throws Exception {
        final var sec1 = (ECPrivateKey) PemPrivateKey.parse(fixture("ec-sec1.pem"));
        final var pkcs8 = (ECPrivateKey) PemPrivateKey.parse(fixture("ec-pkcs8.pem"));
        assertEquals(pkcs8.getS(), sec1.getS());
        assertEquals(pkcs8.getParams().getCurve(), sec1.getParams().getCurve());
    }

    @Test
    public void test_an_ed25519_pkcs8_key_reads() throws Exception {
        assertEquals("EdDSA", PemPrivateKey.parse(fixture("ed25519-pkcs8.pem")).getAlgorithm());
    }

    @Test
    public void test_a_jdk_encoded_key_round_trips() throws Exception {
        final var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(384);
        final var key = generator.generateKeyPair().getPrivate();
        assertArrayEquals(key.getEncoded(),
                PemPrivateKey.parse(TlsFixture.pem("PRIVATE KEY", key.getEncoded())).getEncoded());
    }

    @Test
    public void test_encrypted_keys_are_refused() {
        final var pkcs8 = assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(fixture("rsa-encrypted.pem")));
        assertTrue(pkcs8.getMessage().contains("no unencrypted"));
        final var legacy = assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(fixture("rsa-pkcs1-encrypted.pem")));
        assertEquals("an encrypted private key is not supported", legacy.getMessage());
    }

    @Test
    public void test_text_with_no_key_is_refused() {
        assertThrows(GeneralSecurityException.class, () -> PemPrivateKey.parse("not a key"));
        assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(TlsFixture.pem("CERTIFICATE", new byte[8])));
        assertThrows(GeneralSecurityException.class, () -> PemPrivateKey.parse("-----BEGIN PRIVATE KEY-----\nAAAA"));
        assertThrows(GeneralSecurityException.class, () -> PemPrivateKey.parse("-----BEGIN PRIVATE KEY"));
    }

    @Test
    public void test_damaged_key_bodies_are_refused() {
        assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse("-----BEGIN PRIVATE KEY-----\n!!!\n-----END PRIVATE KEY-----\n"));
        assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(TlsFixture.pem("PRIVATE KEY", new byte[]{0x30, 0x03, 0x02, 0x01, 0x00})));
        assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(TlsFixture.pem("EC PRIVATE KEY", new byte[]{0x02, 0x01, 0x01})));
        assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(TlsFixture.pem("EC PRIVATE KEY", new byte[]{0x30, 0x03, 0x02, 0x01, 0x01})));
        assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(TlsFixture.pem("EC PRIVATE KEY", new byte[]{0x30, 0x05, 0x02, 0x01})));
        assertThrows(GeneralSecurityException.class, () -> PemPrivateKey
                .parse(TlsFixture.pem("EC PRIVATE KEY", new byte[]{0x30, (byte) 0x85, 1, 1, 1, 1, 1})));
        assertThrows(GeneralSecurityException.class,
                () -> PemPrivateKey.parse(TlsFixture.pem("EC PRIVATE KEY", new byte[]{0x30})));
    }
}
