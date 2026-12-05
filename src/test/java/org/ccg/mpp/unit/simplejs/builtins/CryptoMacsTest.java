package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsString;
import org.junit.jupiter.api.Test;

public class CryptoMacsTest {
    private static String str(String source) {
        return ((JsString) Interpreter.run(source)).getValue();
    }

    private static boolean bool(String source) {
        return ((JsBoolean) Interpreter.run(source)).getValue();
    }

    @Test
    public void test_hmac_matches_the_published_vectors() {
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
                str("crypto.hmac('sha-256', 'Jefe', 'what do ya want for nothing?')"));
        assertEquals("effcdf6ae5eb2fa2d27416d5f184df9c259a7c79",
                str("crypto.hmac('sha1', 'Jefe', 'what do ya want for nothing?')"));
        assertEquals("750c783e6ab0b503eaa86e310a5db738",
                str("crypto.hmac('md5', 'Jefe', 'what do ya want for nothing?')"));
        assertEquals(128, str("crypto.hmac('SHA-512', 'Jefe', 'what do ya want for nothing?')").length());
    }

    @Test
    public void test_hmac_takes_typed_arrays_and_an_empty_key() {
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
                str("crypto.hmac('sha-256', new Uint8Array([0x4a, 0x65, 0x66, 0x65]),"
                        + " Buffer.from('what do ya want for nothing?'))"));
        assertEquals("b613679a0814d9ec772f95d778c35fc5ff1697c493715653c6c712144292c5ad",
                str("crypto.hmac('sha-256', '', '')"));
    }

    @Test
    public void test_pbkdf2_matches_rfc_6070() {
        assertEquals("0c60c80f961f0e71f3a9b524af6012062fe037a6",
                str("crypto.pbkdf2('sha-1', 'password', 'salt', 1, 20)"));
        assertEquals("ea6c014dc72d6f8ccd1ed92ace1d41f0d8de8957",
                str("crypto.pbkdf2('sha-1', 'password', 'salt', 2, 20)"));
        assertEquals("4b007901b765489abead49d926f721d065a429c1",
                str("crypto.pbkdf2('sha-1', 'password', 'salt', 4096, 20)"));
        assertEquals("3d2eec4fe41c849b80c8d83662c0e44a8b291a964cf2f07038",
                str("crypto.pbkdf2('sha-1', 'passwordPASSWORDpassword', 'saltSALTsaltSALTsaltSALTsaltSALTsalt',"
                        + " 4096, 25)"));
    }

    @Test
    public void test_pbkdf2_sha256_matches_the_published_vectors() {
        assertEquals("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
                str("crypto.pbkdf2('sha-256', 'password', 'salt', 1, 32)"));
        assertEquals("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a",
                str("crypto.pbkdf2('sha-256', 'password', 'salt', 4096, 32)"));
    }

    @Test
    public void test_md5_hashes_and_buffer_output() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", str("crypto.hash('md5', 'abc')"));
        assertTrue(
                bool("""
                        const digest = crypto.hash('sha-256', 'abc', 'buffer');
                        Buffer.isBuffer(digest) && digest.length === 32 && digest.toString('hex') === crypto.hash('sha-256', 'abc')
                        """));
        assertTrue(bool("""
                const key = crypto.pbkdf2('sha-256', 'password', 'salt', 1, 32, 'buffer');
                Buffer.isBuffer(key) && crypto.hmac('sha-256', key, 'x', 'base64').length === 44
                """));
    }

    @Test
    public void test_pbkdf2_refuses_out_of_range_numbers() {
        for (final var call : new String[]{"crypto.pbkdf2('sha-1', 'p', 's', 0, 20)",
                "crypto.pbkdf2('sha-1', 'p', 's', 1e8, 20)", "crypto.pbkdf2('sha-1', 'p', 's', 1.5, 20)",
                "crypto.pbkdf2('sha-1', 'p', 's', NaN, 20)", "crypto.pbkdf2('sha-1', 'p', 's', 1, 0)",
                "crypto.pbkdf2('sha-1', 'p', 's', 1, 1025)"}) {
            assertThrows(RangeErrorException.class, () -> Interpreter.run(call), call);
        }
    }

    @Test
    public void test_unknown_algorithms_and_encodings_are_type_errors() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("crypto.hmac('md4', 'k', 'd')"));
        assertThrows(TypeErrorException.class, () -> Interpreter.run("crypto.pbkdf2('sha-384', 'p', 's', 1, 20)"));
        assertThrows(TypeErrorException.class, () -> Interpreter.run("crypto.hmac('sha-1', 'k', 'd', 'utf16')"));
    }

    @Test
    public void test_pbkdf2_iterations_are_charged_to_the_instruction_budget() {
        final var limits = new ResourceLimits(50_000, 10_000, -1, false);
        final var result = new SimpleJs().run("return crypto.pbkdf2('sha-256', 'p', 's', 10000000, 32);",
                new SimpleHostBindings(new JsonObject(), null, null, limits));
        assertTrue(result.isError());
        assertTrue(result.getErrorMessage().toLowerCase(Locale.ROOT).contains("instruction"), result.getErrorMessage());
    }
}
