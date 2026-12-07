package org.ccg.mpp.unit.simplejs.builtins;

import static org.ccg.mpp.unit.simplejs.builtins.CryptoSignaturesTest.bool;
import static org.ccg.mpp.unit.simplejs.builtins.CryptoSignaturesTest.literal;
import static org.ccg.mpp.unit.simplejs.builtins.CryptoSignaturesTest.pairFor;
import static org.ccg.mpp.unit.simplejs.builtins.CryptoSignaturesTest.privatePem;
import static org.ccg.mpp.unit.simplejs.builtins.CryptoSignaturesTest.publicPem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Objects;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class CryptoSignatureErrorsTest {

    @BeforeAll
    public static void generateKeys() throws GeneralSecurityException {
        CryptoSignaturesTest.generateKeys();
    }

    static String fixture(String name) {
        try (InputStream in = Objects
                .requireNonNull(CryptoSignatureErrorsTest.class.getResourceAsStream("/simplejs/tls/" + name))) {
            return new String(in.readAllBytes(), StandardCharsets.US_ASCII);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(unreadable);
        }
    }

    private static String typeError(String source) {
        return assertThrows(TypeErrorException.class, () -> Interpreter.run(source)).getMessage();
    }

    private static String rsaKey() {
        return literal(privatePem(pairFor("RS256")));
    }

    @Test
    public void test_an_unknown_algorithm_is_a_type_error() {
        assertEquals("crypto.sign: unsupported algorithm 'HS256': expected RS256, RS384, RS512, PS256, PS384, PS512,"
                + " ES256, ES384, ES512 or EdDSA", typeError("crypto.sign('HS256', " + rsaKey() + ", 'x')"));
        assertEquals("crypto.verify: unsupported algorithm 'none': expected RS256, RS384, RS512, PS256, PS384, PS512,"
                + " ES256, ES384, ES512 or EdDSA", typeError("crypto.verify('none', 'k', 'x', '00')"));
    }

    @Test
    public void test_the_key_must_fit_the_algorithm() {
        assertEquals("crypto.sign: RS256 needs an RSA key, not EC",
                typeError("crypto.sign('RS256', " + literal(privatePem(pairFor("ES256"))) + ", 'x')"));
        assertEquals("crypto.sign: ES256 needs an EC P-256 key, not RSA",
                typeError("crypto.sign('ES256', " + rsaKey() + ", 'x')"));
        assertEquals("crypto.verify: ES256 needs an EC P-256 key, not EC",
                typeError("crypto.verify('ES256', " + literal(publicPem(pairFor("ES384"))) + ", 'x', '00')"));
        assertEquals("crypto.verify: PS256 needs an RSA key, not EC",
                typeError("crypto.verify('PS256', " + literal(fixture("ec-public-spki.pem")) + ", 'x', '00')"));
    }

    @Test
    public void test_keys_must_be_readable_pem_strings() {
        assertEquals("crypto.sign: the key must be a PEM string, a JWK or a CryptoKey",
                typeError("crypto.sign('RS256', 42, 'x')"));
        assertEquals("crypto.verify: the key must be a PEM string, a JWK or a CryptoKey",
                typeError("crypto.verify('RS256', null, 'x', '00')"));
        assertEquals("crypto.sign: no unencrypted PKCS#8, RSA or EC private key",
                typeError("crypto.sign('RS256', " + literal(publicPem(pairFor("RS256"))) + ", 'x')"));
        assertEquals("crypto.sign: an encrypted private key is not supported",
                typeError("crypto.sign('RS256', " + literal(fixture("rsa-pkcs1-encrypted.pem")) + ", 'x')"));
        assertEquals("crypto.verify: no PUBLIC KEY, RSA PUBLIC KEY or CERTIFICATE block in the key",
                typeError("crypto.verify('RS256', " + rsaKey() + ", 'x', '00')"));
        assertEquals("crypto.verify: the public key could not be read", typeError(
                "crypto.verify('RS256', '-----BEGIN PUBLIC KEY-----\\nAAAA\\n-----END PUBLIC KEY-----', 'x', '00')"));
    }

    @Test
    public void test_a_signature_that_cannot_be_decoded_or_has_the_wrong_shape_is_simply_invalid() {
        final var pub = literal(publicPem(pairFor("ES256")));
        assertFalse(bool("crypto.verify('ES256', " + pub + ", 'x', 'not hex')"));
        assertFalse(bool("crypto.verify('ES256', " + pub + ", 'x', '!!!', 'base64')"));
        assertFalse(bool("crypto.verify('ES256', " + pub + ", 'x', '00ff')"));
        assertFalse(
                bool("crypto.verify('RS256', " + literal(publicPem(pairFor("RS256"))) + ", 'x', new Uint8Array(3))"));
    }

    @Test
    public void test_unknown_encodings_are_type_errors() {
        assertEquals("Unsupported encoding 'utf8': expected hex, base64 or base64url",
                typeError("crypto.verify('RS256', " + literal(publicPem(pairFor("RS256"))) + ", 'x', '00', 'utf8')"));
        assertEquals("Unsupported encoding 'latin1': expected hex, base64, base64url or buffer",
                typeError("crypto.sign('RS256', " + rsaKey() + ", 'x', 'latin1')"));
    }
}
