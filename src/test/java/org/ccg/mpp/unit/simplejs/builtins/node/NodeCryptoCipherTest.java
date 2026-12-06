package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeCryptoCipherTest {
    @Test
    public void test_block_and_stream_ciphers_match_known_answers() {
        assertRun(
                "[\"bb2d897af6953cef1bc5f2e99d87054f185708f393b9c70810e8396fc4a1520e2621"
                        + "14dd4eee9fd5d498c8d2f747db1b\",\"some plaintext that spans blocks\",\"74d6"
                        + "9547d542b03eb70ebb920bb5b3a4d771f5f592e493f3f008bc74ef12902d\",\"some pl"
                        + "aintext that spans blocks\",\"370f94d3c97f926f982daab40a86fb4edddf48e4cf"
                        + "66020f12d53edc2f4334fd6dd8d1a9968930500c95bca43d084e23\",\"some plaintex"
                        + "t that spans blocks\",\"8f834a4592b4acd445b1fa73ead60078d38a9ef719d8aa6f"
                        + "962dc3642444a4165e7418667f0f0f749e30dd5cf40e132a\",\"some plaintext that"
                        + " spans blocks\",\"e2207fe589d5430a2f572518f4b9f2c82f57f33d00a0a46c6c411d"
                        + "056bdca35c\",\"some plaintext that spans blocks\"]",
                """
                        import { createCipheriv, createDecipheriv } from "crypto";
                        const key = Buffer.alloc(32, 7);
                        const iv = Buffer.alloc(16, 9);
                        const out = [];
                        for (const name of ["aes-256-cbc", "aes-256-ctr", "aes-128-ecb", "aes-192-cbc", "aes-128-ctr"]) {
                            const size = Number(name.slice(4, 7)) / 8;
                            const vector = name.endsWith("ecb") ? null : iv;
                            const cipher = createCipheriv(name, key.subarray(0, size), vector);
                            const encrypted = cipher.update("some plaintext that spans blocks", "utf8", "hex") + cipher.final("hex");
                            const decipher = createDecipheriv(name, key.subarray(0, size), vector);
                            out.push(encrypted, decipher.update(encrypted, "hex", "utf8") + decipher.final("utf8"));
                        }
                        return JSON.stringify(out);
                        """);
    }

    @Test
    public void test_auto_padding_can_be_turned_off() {
        assertRun(
                "[\"7176f5ad3202ddb466ed0f981e6f764587569362630073b11f33181af2f134b8\",\"0"
                        + "101010101010101010101010101010101010101010101010101010101010101\",[\"non"
                        + "e\",\"ERR_OSSL_BAD_DECRYPT\"]]",
                """
                        import { createCipheriv, createDecipheriv } from "crypto";
                        const key = Buffer.alloc(32, 7);
                        const iv = Buffer.alloc(16, 9);
                        const cipher = createCipheriv("aes-256-cbc", key, iv).setAutoPadding(false);
                        const encrypted = Buffer.concat([cipher.update(Buffer.alloc(32, 1)), cipher.final()]);
                        const decipher = createDecipheriv("aes-256-cbc", key, iv);
                        decipher.setAutoPadding(false);
                        const failures = [];
                        for (const attempt of [() => createCipheriv("aes-256-cbc", key, iv).setAutoPadding(false).update(Buffer.alloc(5))
                            && createCipheriv("aes-256-cbc", key, iv).setAutoPadding(false).final(),
                            () => { const broken = createDecipheriv("aes-256-cbc", key, iv); broken.update(Buffer.alloc(16)); broken.final(); }]) {
                            try { attempt(); failures.push("none"); } catch (error) { failures.push(error.code); }
                        }
                        return JSON.stringify([encrypted.toString("hex"), Buffer.concat([decipher.update(encrypted), decipher.final()])
                            .toString("hex"), failures]);
                        """);
    }

    @Test
    public void test_gcm_authenticates_its_data_and_tag() {
        assertRun("[\"TT0KbzZHfjW59jEwjw==\",\"6c9f02ce2b54f4ee82ecd9a1\",\"héllo wörld\",\"erro"
                + "r:1C800064:Provider routines::bad decrypt\",\"error:1C800064:Provider ro" + "utines::bad decrypt\"]",
                """
                        import { createCipheriv, createDecipheriv } from "crypto";
                        const key = Buffer.alloc(32, 7);
                        const iv = Buffer.alloc(12, 3);
                        const cipher = createCipheriv("aes-256-gcm", key, iv, { authTagLength: 12 });
                        cipher.setAAD(Buffer.from("hdr"));
                        const encrypted = cipher.update("héllo wörld", "utf8", "base64") + cipher.final("base64");
                        const tag = cipher.getAuthTag();
                        const open = (aad, authTag) => {
                            const decipher = createDecipheriv("aes-256-gcm", key, iv, { authTagLength: 12 });
                            decipher.setAAD(Buffer.from(aad));
                            decipher.setAuthTag(authTag);
                            try { return decipher.update(encrypted, "base64", "utf8") + decipher.final("utf8"); } catch (error) {
                                return error.message;
                            }
                        };
                        return JSON.stringify([encrypted, tag.toString("hex"), open("hdr", tag), open("other", tag),
                            open("hdr", Buffer.alloc(12))]);
                        """);
    }

    @Test
    public void test_gcm_decryption_accepts_the_tag_after_the_data() {
        assertRun("[\"late tag\",16]",
                """
                        import { createCipheriv, createDecipheriv, randomBytes } from "crypto";
                        const key = randomBytes(16);
                        const iv = randomBytes(12);
                        const cipher = createCipheriv("aes-128-gcm", key, iv);
                        const encrypted = Buffer.concat([cipher.update("late tag"), cipher.final()]);
                        const decipher = createDecipheriv("aes-128-gcm", key, iv);
                        const first = decipher.update(encrypted);
                        decipher.setAuthTag(cipher.getAuthTag());
                        return JSON.stringify([Buffer.concat([first, decipher.final()]).toString(), cipher.getAuthTag().length]);
                        """);
    }

    @Test
    public void test_chacha20_poly1305_matches_known_answers() {
        assertRun("[\"8ac42e\",\"11f1d5644b134c5ae241633488927b74\",\"abc\"]", """
                import { createCipheriv, createDecipheriv } from "crypto";
                const key = Buffer.alloc(32, 7);
                const iv = Buffer.alloc(12, 3);
                const cipher = createCipheriv("chacha20-poly1305", key, iv, { authTagLength: 16 });
                cipher.setAAD(Buffer.from("aad"));
                const encrypted = Buffer.concat([cipher.update("abc"), cipher.final()]);
                const decipher = createDecipheriv("chacha20-poly1305", key, iv, { authTagLength: 16 });
                decipher.setAAD(Buffer.from("aad"));
                decipher.setAuthTag(cipher.getAuthTag());
                return JSON.stringify([encrypted.toString("hex"), cipher.getAuthTag().toString("hex"),
                    Buffer.concat([decipher.update(encrypted), decipher.final()]).toString()]);
                """);
    }

    @Test
    public void test_streamed_output_encodings_join_to_the_whole() {
        assertRun("[\"9VS4EfsF9jkWizYTmA==\",\"€€éabcde\"]",
                """
                        import { createCipheriv, createDecipheriv } from "crypto";
                        const key = Buffer.alloc(16, 1);
                        const iv = Buffer.alloc(16, 2);
                        const cipher = createCipheriv("aes-128-ctr", key, iv);
                        const parts = ["€€", "é", "abcde"].map((text) => cipher.update(text, "utf8", "base64"));
                        parts.push(cipher.final("base64"));
                        const decipher = createDecipheriv("aes-128-ctr", key, iv);
                        const bytes = Buffer.from(parts.join(""), "base64");
                        const text = decipher.update(bytes.subarray(0, 2), undefined, "utf8") + decipher.update(bytes.subarray(2),
                            undefined, "utf8") + decipher.final("utf8");
                        return JSON.stringify([parts.join(""), text]);
                        """);
    }

    @Test
    public void test_cipher_arguments_are_validated() {
        assertRun("[\"RangeError:ERR_CRYPTO_INVALID_KEYLEN\",\"TypeError:ERR_CRYPTO_INVALID_"
                + "IV\",\"TypeError:ERR_CRYPTO_INVALID_AUTH_TAG\",\"Error:ERR_CRYPTO_INVALID_"
                + "STATE\",\"Error:ERR_OSSL_TAG_NOT_SET\",\"Error:undefined\",\"Error:ERR_CRYPT" + "O_INVALID_STATE\"]",
                """
                        import { createCipheriv, createDecipheriv } from "crypto";
                        const key = Buffer.alloc(32);
                        const failures = [];
                        for (const attempt of [() => createCipheriv("aes-256-gcm", key.subarray(1), Buffer.alloc(12)),
                            () => createCipheriv("aes-256-cbc", key, Buffer.alloc(12)), () => createCipheriv("aes-256-gcm", key,
                                Buffer.alloc(12), { authTagLength: 3 }), () => createCipheriv("aes-256-cbc", key, Buffer.alloc(16)).getAuthTag(),
                            () => createDecipheriv("aes-256-gcm", key, Buffer.alloc(12)).final(), () => {
                                const cipher = createCipheriv("aes-256-cbc", key, Buffer.alloc(16));
                                cipher.final();
                                cipher.update("x");
                            }, () => createCipheriv("aes-256-cbc", key, Buffer.alloc(16)).setAAD(Buffer.alloc(1))]) {
                            try { attempt(); failures.push("none"); } catch (error) { failures.push(`${error.name}:${error.code}`); }
                        }
                        return JSON.stringify(failures);
                        """);
    }
}
