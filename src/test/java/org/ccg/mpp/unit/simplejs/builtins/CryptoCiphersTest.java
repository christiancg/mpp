package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.values.JsString;
import org.junit.jupiter.api.Test;

public class CryptoCiphersTest {
    private static final String ZERO_KEY = "new Uint8Array(16)";
    private static final String ZERO_IV = "{ iv: new Uint8Array(12), encoding: 'hex' }";

    private static String str(String source) {
        return ((JsString) Interpreter.run(source)).getValue();
    }

    @Test
    public void test_aes_128_gcm_matches_the_nist_vectors() {
        assertEquals("58e2fccefa7e3061367f1d57a4e7455a",
                str("crypto.encrypt('aes-128-gcm', " + ZERO_KEY + ", new Uint8Array(0), " + ZERO_IV + ")"));
        assertEquals("0388dace60b6a392f328c2b971b2fe78ab6e47d42cec13bdf53a67b21257bddf",
                str("crypto.encrypt('AES-128-GCM', " + ZERO_KEY + ", new Uint8Array(16), " + ZERO_IV + ")"));
    }

    @Test
    public void test_a_script_ciphertext_decrypts_with_the_jdk_and_the_other_way_round()
            throws GeneralSecurityException {
        final var key = countingAes256Key();
        final var iv = new byte[12];
        final var scriptCiphertext = str("const key = new Uint8Array(32).map((_, i) => i);"
                + " crypto.encrypt('aes-256-gcm', key, 'secret ☕', { iv: new Uint8Array(12), additionalData: 'header',"
                + " encoding: 'base64' })");
        final var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD("header".getBytes(StandardCharsets.UTF_8));
        assertArrayEquals("secret ☕".getBytes(StandardCharsets.UTF_8),
                cipher.doFinal(java.util.Base64.getDecoder().decode(scriptCiphertext)));
        final var jdk = Cipher.getInstance("AES/GCM/NoPadding");
        jdk.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(96, iv));
        final var jdkCiphertext = HexFormat.of().formatHex(jdk.doFinal("from java".getBytes(StandardCharsets.UTF_8)));
        assertEquals("from java",
                str("const key = new Uint8Array(32).map((_, i) => i);" + " crypto.decrypt('aes-256-gcm', key, '"
                        + jdkCiphertext + "', { iv: new Uint8Array(12), tagLength: 96,"
                        + " encoding: 'hex' }).toString()"));
    }

    @Test
    public void test_round_trips_return_buffers_and_take_buffers() {
        assertEquals("true|21|hello", str("""
                const key = crypto.getRandomValues(new Uint8Array(24));
                const iv = crypto.getRandomValues(new Uint8Array(12));
                const sealed = crypto.encrypt("aes-192-gcm", key, "hello", { iv });
                const opened = crypto.decrypt("aes-192-gcm", key, sealed, { iv });
                [sealed instanceof Uint8Array, sealed.length, opened.toString()].join("|")"""));
    }

    @Test
    public void test_any_change_fails_authentication() {
        final var setup = "const key = new Uint8Array(16); const iv = new Uint8Array(12);"
                + " const sealed = crypto.encrypt('aes-128-gcm', key, 'data', { iv, additionalData: 'aad' });";
        final var failures = new String[]{
                "sealed[0] ^= 1; crypto.decrypt('aes-128-gcm', key, sealed, { iv, additionalData: 'aad' })",
                "crypto.decrypt('aes-128-gcm', key, sealed, { iv, additionalData: 'other' })",
                "crypto.decrypt('aes-128-gcm', key, sealed, { iv: new Uint8Array(12).fill(1), additionalData: 'aad' })",
                "crypto.decrypt('aes-128-gcm', new Uint8Array(16).fill(2), sealed, { iv, additionalData: 'aad' })"};
        for (final var failure : failures) {
            assertEquals(
                    "Error: crypto.decrypt: authentication failed (wrong key, iv, additional data or a changed"
                            + " ciphertext)",
                    str(setup + "let message = 'no error'; try { " + failure + "; }"
                            + " catch (e) { message = e.name + ': ' + e.message; } message"));
        }
    }

    @Test
    public void test_arguments_are_validated() {
        assertEquals(
                "crypto.encrypt: unsupported algorithm 'aes-256-cbc': expected aes-128-gcm, aes-192-gcm or aes-256-gcm",
                assertThrows(TypeErrorException.class,
                        () -> Interpreter.run(
                                "crypto.encrypt('aes-256-cbc', new Uint8Array(32), 'x', { iv: new Uint8Array(12) })"))
                        .getMessage());
        assertEquals("crypto.encrypt: aes-256-gcm needs a 32-byte key, not 16 bytes",
                assertThrows(RangeErrorException.class,
                        () -> Interpreter.run(
                                "crypto.encrypt('aes-256-gcm', new Uint8Array(16), 'x', { iv: new Uint8Array(12) })"))
                        .getMessage());
        assertEquals("crypto.encrypt: the options must be an object with an iv", assertThrows(TypeErrorException.class,
                () -> Interpreter.run("crypto.encrypt('aes-128-gcm', new Uint8Array(16), 'x')")).getMessage());
        assertEquals("crypto.encrypt: iv must be a non-empty Uint8Array, ArrayBuffer or DataView",
                assertThrows(TypeErrorException.class,
                        () -> Interpreter
                                .run("crypto.encrypt('aes-128-gcm', new Uint8Array(16), 'x', { iv: 'not bytes' })"))
                        .getMessage());
        assertEquals("crypto.encrypt: tagLength must be 96, 104, 112, 120 or 128 bits",
                assertThrows(RangeErrorException.class,
                        () -> Interpreter
                                .run("crypto.encrypt('aes-128-gcm', new Uint8Array(16), 'x', { iv: new Uint8Array(12),"
                                        + " tagLength: 64 })"))
                        .getMessage());
        assertEquals("crypto.decrypt: pass the ciphertext as a Buffer, or give its encoding",
                assertThrows(TypeErrorException.class, () -> Interpreter
                        .run("crypto.decrypt('aes-128-gcm', new Uint8Array(16), 'abcd', { iv: new Uint8Array(12) })"))
                        .getMessage());
        assertEquals("crypto.decrypt: the ciphertext is not valid hex",
                assertThrows(TypeErrorException.class,
                        () -> Interpreter
                                .run("crypto.decrypt('aes-128-gcm', new Uint8Array(16), 'zz', { iv: new Uint8Array(12),"
                                        + " encoding: 'hex' })"))
                        .getMessage());
        assertEquals("ok",
                str("crypto.encrypt('aes-128-gcm', new Uint8Array(16), 'x', { iv: new DataView(new ArrayBuffer(12)) })"
                        + ".length === 17 && crypto.encrypt('aes-128-gcm', new Uint8Array(16), 'x', { iv: new ArrayBuffer(12),"
                        + " encoding: 'base64url' }).length > 0 ? 'ok' : 'bad'"));
    }

    private static byte[] countingAes256Key() {
        final var bytes = new byte[32];
        for (var i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        return bytes;
    }
}
