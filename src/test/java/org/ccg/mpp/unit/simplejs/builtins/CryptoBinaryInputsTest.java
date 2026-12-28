package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.junit.jupiter.api.Test;

public class CryptoBinaryInputsTest {
    private static final String KINDS = """
            const typed = Uint8Array.from({ length: 16 }, (_, i) => i * 7);
            const padded = new Uint8Array(24);
            padded.set(typed, 5);
            const kinds = [typed, typed.buffer, new DataView(typed.buffer), new DataView(padded.buffer, 5, 16),
                padded.subarray(5, 21), new Uint16Array(typed.buffer)];
            const iv = new Uint8Array(12);
            """;

    private static String str(String source) {
        return JsCoercion.toStr(Interpreter.run(source), null);
    }

    private static void assertEveryKindAnswersAlike(String call) {
        assertEquals("1", str(KINDS + "new Set(kinds.map(input => " + call + ")).size"), call);
    }

    @Test
    public void test_every_binary_kind_gives_the_same_answer() {
        assertEveryKindAnswersAlike("crypto.hash('sha256', input)");
        assertEveryKindAnswersAlike("crypto.hmac('sha256', input, 'data')");
        assertEveryKindAnswersAlike("crypto.hmac('sha256', 'key', input)");
        assertEveryKindAnswersAlike("crypto.pbkdf2('sha256', input, 'salt', 2, 16)");
        assertEveryKindAnswersAlike("crypto.pbkdf2('sha256', 'password', input, 2, 16)");
        assertEveryKindAnswersAlike("crypto.encrypt('aes-128-gcm', typed, input, { iv, encoding: 'hex' })");
        assertEveryKindAnswersAlike("crypto.encrypt('aes-128-gcm', input, 'x', { iv, encoding: 'hex' })");
        assertEveryKindAnswersAlike(
                "crypto.encrypt('aes-128-gcm', typed, 'x', { iv, additionalData: input, encoding: 'hex' })");
        assertEveryKindAnswersAlike("crypto.encrypt('aes-128-gcm', typed, 'x', { iv: input, encoding: 'hex' })");
    }

    @Test
    public void test_encrypted_binary_data_decrypts_to_its_own_bytes() {
        assertEquals("true", str(
                KINDS + """
                        kinds.every(input => {
                            const sealed = crypto.encrypt('aes-128-gcm', typed, input, { iv });
                            const copy = new Uint8Array(sealed);
                            return [sealed, copy.buffer, new DataView(copy.buffer)].every(
                                ciphertext => crypto.timingSafeEqual(crypto.decrypt('aes-128-gcm', typed, ciphertext, { iv }), typed));
                        })
                        """));
    }

    @Test
    public void test_binary_data_and_signatures_verify() throws Exception {
        final var generator = KeyPairGenerator.getInstance("Ed25519");
        final KeyPair pair = generator.generateKeyPair();
        final var encoder = Base64.getMimeEncoder();
        final var script = "const privateKey = `-----BEGIN PRIVATE KEY-----\n"
                + encoder.encodeToString(pair.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----`;"
                + "const publicKey = `-----BEGIN PUBLIC KEY-----\n"
                + encoder.encodeToString(pair.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----`;" + KINDS + """
                        kinds.every(input => {
                            const signature = new Uint8Array(crypto.sign('EdDSA', privateKey, input, 'buffer'));
                            return [signature, signature.buffer, new DataView(signature.buffer)].every(
                                signed => crypto.verify('EdDSA', publicKey, typed, signed))
                                && !crypto.verify('EdDSA', publicKey, '[object DataView]', signature);
                        })
                        """;
        assertEquals("true", str(script));
    }

    @Test
    public void test_an_out_of_bounds_view_is_refused_and_text_is_still_utf8() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("const b = new ArrayBuffer(8);"
                + " const v = new DataView(b); b.transfer(); crypto.hash('sha256', v)"));
        assertEquals("true", str("crypto.hash('md5', 'é') === crypto.hash('md5', new Uint8Array([0xc3, 0xa9]))"));
    }
}
