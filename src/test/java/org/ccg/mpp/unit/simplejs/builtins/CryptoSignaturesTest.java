package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.unit.simplejs.host.TlsFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class CryptoSignaturesTest {
    private static final String DATA = "header.payload ☕";
    private static final Map<String, String> JDK_NAMES = Map.of("RS256", "SHA256withRSA", "RS384", "SHA384withRSA",
            "RS512", "SHA512withRSA", "ES256", "SHA256withECDSAinP1363Format", "ES384", "SHA384withECDSAinP1363Format",
            "ES512", "SHA512withECDSAinP1363Format", "PS256", "RSASSA-PSS", "PS384", "RSASSA-PSS", "PS512",
            "RSASSA-PSS");
    private static KeyPair rsa;
    private static KeyPair p256;
    private static KeyPair p384;
    private static KeyPair p521;

    @BeforeAll
    public static void generateKeys() throws GeneralSecurityException {
        rsa = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        p256 = ec("secp256r1");
        p384 = ec("secp384r1");
        p521 = ec("secp521r1");
    }

    private static KeyPair ec(String curve) throws GeneralSecurityException {
        final var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec(curve));
        return generator.generateKeyPair();
    }

    static KeyPair pairFor(String algorithm) {
        return switch (algorithm.toUpperCase(Locale.ROOT)) {
            case "ES256" -> p256;
            case "ES384" -> p384;
            case "ES512" -> p521;
            default -> rsa;
        };
    }

    static String literal(String text) {
        return "'" + text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'";
    }

    static String privatePem(KeyPair pair) {
        return TlsFixture.pem("PRIVATE KEY", pair.getPrivate().getEncoded());
    }

    static String publicPem(KeyPair pair) {
        return TlsFixture.pem("PUBLIC KEY", pair.getPublic().getEncoded());
    }

    static String str(String source) {
        return ((JsString) Interpreter.run(source)).getValue();
    }

    static boolean bool(String source) {
        return ((JsBoolean) Interpreter.run(source)).getValue();
    }

    private static Signature jdk(String algorithm) throws GeneralSecurityException {
        final var signature = Signature.getInstance(JDK_NAMES.get(algorithm));
        if (algorithm.startsWith("PS")) {
            final var hash = "SHA-" + algorithm.substring(2);
            signature.setParameter(new PSSParameterSpec(hash, "MGF1", new MGF1ParameterSpec(hash),
                    Integer.parseInt(algorithm.substring(2)) / 8, 1));
        }
        return signature;
    }

    private static String scriptSignature(String algorithm) {
        return str("crypto.sign(" + literal(algorithm) + ", " + literal(privatePem(pairFor(algorithm))) + ", "
                + literal(DATA) + ")");
    }

    @ParameterizedTest
    @ValueSource(strings = {"RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512"})
    public void test_a_script_signature_verifies_with_the_jdk(String algorithm) throws GeneralSecurityException {
        final var verifier = jdk(algorithm);
        verifier.initVerify(pairFor(algorithm).getPublic());
        verifier.update(DATA.getBytes(StandardCharsets.UTF_8));
        assertTrue(verifier.verify(HexFormat.of().parseHex(scriptSignature(algorithm))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512"})
    public void test_a_jdk_signature_verifies_in_a_script_and_a_changed_message_does_not(String algorithm)
            throws GeneralSecurityException {
        final var signer = jdk(algorithm);
        signer.initSign(pairFor(algorithm).getPrivate());
        signer.update(DATA.getBytes(StandardCharsets.UTF_8));
        final var signature = HexFormat.of().formatHex(signer.sign());
        final var key = literal(publicPem(pairFor(algorithm)));
        assertTrue(bool("crypto.verify('" + algorithm + "', " + key + ", " + literal(DATA) + ", '" + signature + "')"));
        assertFalse(bool("crypto.verify('" + algorithm + "', " + key + ", 'other', '" + signature + "')"));
    }

    @Test
    public void test_rsa_pkcs1_signatures_are_deterministic_and_equal_the_jdk() throws GeneralSecurityException {
        final var signer = jdk("RS256");
        signer.initSign(rsa.getPrivate());
        signer.update(DATA.getBytes(StandardCharsets.UTF_8));
        assertEquals(HexFormat.of().formatHex(signer.sign()), scriptSignature("rs256"));
    }

    @Test
    public void test_ecdsa_signatures_are_raw_r_and_s_of_the_curve_size() {
        assertEquals(64 * 2, scriptSignature("ES256").length());
        assertEquals(96 * 2, scriptSignature("ES384").length());
        assertEquals(132 * 2, scriptSignature("ES512").length());
    }

    @Test
    public void test_output_encodings_and_signature_inputs_round_trip() {
        final var key = literal(privatePem(p256));
        final var pub = literal(publicPem(p256));
        assertTrue(bool("crypto.verify('ES256', " + pub + ", 'x', crypto.sign('ES256', " + key + ", 'x', 'base64url'),"
                + " 'base64url')"));
        assertTrue(bool("crypto.verify('ES256', " + pub + ", 'x', crypto.sign('ES256', " + key + ", 'x', 'base64'),"
                + " 'base64')"));
        assertTrue(bool("crypto.verify('ES256', " + pub + ", new Uint8Array([120]), crypto.sign('ES256', " + key
                + ", Buffer.from('x'), 'buffer'))"));
        assertFalse(str("crypto.sign('ES256', " + key + ", 'x', 'base64url')").contains("="));
    }

    @Test
    public void test_base64url_is_an_output_encoding_for_hash_and_hmac_too() {
        assertEquals("ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0", str("crypto.hash('sha256', 'abc', 'base64url')"));
        assertEquals(43, str("crypto.hmac('sha256', 'k', 'abc', 'base64url')").length());
    }

    @Test
    public void test_a_jwt_signed_in_a_script_verifies_with_the_jdk() throws GeneralSecurityException {
        final var jwt = str("const b64 = (o) => Buffer.from(JSON.stringify(o)).toString('base64url');\n"
                + "const input = b64({ alg: 'RS256', typ: 'JWT' }) + '.' + b64({ sub: 'mpp', iat: 1765000000 });\n"
                + "input + '.' + crypto.sign('RS256', " + literal(privatePem(rsa)) + ", input, 'base64url')");
        final var parts = jwt.split("\\.");
        final var verifier = jdk("RS256");
        verifier.initVerify(rsa.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])));
    }

    @Test
    public void test_pss_accepts_an_rsassa_pss_key() throws GeneralSecurityException {
        final var pss = KeyPairGenerator.getInstance("RSASSA-PSS").generateKeyPair();
        final var signature = str("crypto.sign('PS256', " + literal(privatePem(pss)) + ", 'x')");
        assertTrue(bool("crypto.verify('PS256', " + literal(publicPem(pss)) + ", 'x', '" + signature + "')"));
    }

    @Test
    public void test_the_same_rsa_key_reads_from_every_pem_form() {
        final var keys = CryptoSignatureErrorsTest.fixture("rsa-pkcs1.pem");
        final var signature = str("crypto.sign('RS256', " + literal(keys) + ", 'x')");
        assertArrayEquals(new boolean[]{true, true, true},
                new boolean[]{verifiesWith("rsa-public-pkcs1.pem", signature),
                        verifiesWith("rsa-public-spki.pem", signature), verifiesWith("rsa-cert.pem", signature)});
        assertEquals(signature,
                str("crypto.sign('RS256', " + literal(CryptoSignatureErrorsTest.fixture("rsa-pkcs8.pem")) + ", 'x')"));
    }

    private static boolean verifiesWith(String fixture, String signature) {
        return bool("crypto.verify('RS256', " + literal(CryptoSignatureErrorsTest.fixture(fixture)) + ", 'x', '"
                + signature + "')");
    }
}
