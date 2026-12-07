package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeCryptoHashTest {
    @Test
    public void test_create_hash_supports_every_listed_digest_and_alias() {
        assertRun("[\"OuWZJwsKgv-0zjfiQj1H3A\",\"vD-dBPL12TEWIADWWLFk-Fw9N_4\",\"xP7BwO0m438Yh"
                + "XqE5YhIYQJk-sIrvAAUlq9KGQ\",\"92M69AW-huoQF40ifQj83bxccS1KW-HOGcXYx2k30O"
                + "Q\",\"map_orPZkbsGG9emJrCQIeh7HvhA9bZmDbyCiIt9AHzl1pFE9SXYvLm9RWebTkGI\","
                + "\"djxg5x-v-QC7NU6ayrgnjcfHi5bNzCHIzTu2lSr6z38qnwYoppGU0NSj0cYvTIH39kyll"
                + "75NhhZetDeAnEQqPA\",\"gKUWEmlQA70BOFUXUaePBjfmvus7yQbYWL6oPg\",\"pKliqNMXS"
                + "diiu574-XvvxACOFXMaoz9YqtdCNbvWCaA\",\"3hglMCa1xcb7wZMhcKeMuIlMPEemTvkR8"
                + "bz4ig\",\"WSLaa24kyX5ZK4JDVRTQcfHEaqrbwQ0F5ya52GBlcuY\",\"cyBMyUIxNZth600s"
                + "wV8MG81wAIDj8vNM1uV4xAF8zXukf6LgOab4ysPmSZJH3ykk\",\"SiX-whUc7MaCyihcNuw"
                + "x76eNoCgdr_5wr_mwnKbOHBa--JmjdkecIv8iK9naJMW9xUCiMdInmq7x3MwuNJUY3A\",\""
                + "92M69AW-huoQF40ifQj83bxccS1KW-HOGcXYx2k30OQ\",\"92M69AW-huoQF40ifQj83bxc" + "cS1KW-HOGcXYx2k30OQ\"]",
                """
                        import crypto from "node:crypto";
                        const names = ["md5", "sha1", "sha224", "sha256", "sha384", "sha512", "sha512-224", "sha512-256", "sha3-224",
                            "sha3-256", "sha3-384", "sha3-512", "RSA-SHA256", "SHA256"];
                        return JSON.stringify(names.map((name) => crypto.createHash(name).update("x").update(Buffer.from([1, 2]))
                            .digest("base64url")));
                        """);
    }

    @Test
    public void test_digest_encodings_and_one_shot_hash() {
        assertRun(
                "[32,true,\"c22b5f9178342609428d6f51b2c5af4c0bde6a42\",16,\"a9993e36470681"
                        + "6aba3e25717850c26c9cd0d89d\",\"ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAF" + "a0=\"]",
                """
                        import { createHash, hash } from "crypto";
                        const digest = createHash("sha256").update("héllo", "utf8").digest();
                        return JSON.stringify([digest.length, Buffer.isBuffer(digest), createHash("sha1").update("6869", "hex").digest("hex"),
                            createHash("md5").update("aGk=", "base64").digest("latin1").length, hash("sha1", "abc"),
                            hash("sha256", "abc", "base64")]);
                        """);
    }

    @Test
    public void test_copy_forks_the_running_state() {
        assertRun("[\"fb8e20fc2e4c3f248c60c39bd652f3c1347298bb977b8b4d5903b85055620603\",\"c"
                + "a978112ca1bbdcafac231b39a23dc4da786eff8147c4e72b9807785afee48bb\",\"fb8e"
                + "20fc2e4c3f248c60c39bd652f3c1347298bb977b8b4d5903b85055620603\"]", """
                        import { createHash } from "crypto";
                        const running = createHash("sha256").update("a");
                        const fork = running.copy();
                        return JSON.stringify([running.update("b").digest("hex"), fork.digest("hex"),
                            createHash("sha256").update("ab").digest("hex")]);
                        """);
    }

    @Test
    public void test_a_finished_hash_refuses_more_work_and_unknown_digests_fail() {
        assertRun(
                "[\"Error:ERR_CRYPTO_HASH_FINALIZED\",\"Error:ERR_CRYPTO_HASH_FINALIZED\",\""
                        + "Error:ERR_CRYPTO_HASH_FINALIZED\",\"Error:undefined\",\"TypeError:ERR_CRYP"
                        + "TO_INVALID_DIGEST\",\"TypeError:ERR_INVALID_ARG_TYPE\"]",
                """
                        import { createHash, createHmac } from "crypto";
                        const failures = [];
                        const finished = createHash("sha256");
                        finished.digest();
                        for (const attempt of [() => finished.update("x"), () => finished.digest(), () => finished.copy(),
                            () => createHash("nope"), () => createHmac("nope", "key"), () => createHash("sha256").update(42)]) {
                            try { attempt(); failures.push("none"); } catch (error) { failures.push(`${error.name}:${error.code}`); }
                        }
                        return JSON.stringify(failures);
                        """);
    }

    @Test
    public void test_hmac_matches_known_answers_for_every_digest() {
        assertRun(
                "[\"0ea648c053a17aea7097ef74b6d7c8e936aeaace\",\"ac073b1ca45180c3c932ab7d4"
                        + "c5048bd4a111e9d0b354763541744ccaaf54bf3\",\"138fd49e9d9cd6ed4d278dadce1f"
                        + "fcc6911cd7038ed4f343e0009d0920ba9d44f23ba231f8891c07e7b1c22612fc4c8e7b"
                        + "a9cab71b9b37b2978945cd01970f57\",\"2b64fc96cb84bac8f9b04d0a16ae2a3a9b4a4"
                        + "76a7b5706ef34b75a83bce08ebb\",\"78b1c758160dcd1adb192f760f4a9772\",\"f7bc8"
                        + "3f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8\",\"T8O36vNN"
                        + "fllKb1HZUXulQ6v0EGeydYf/2CujWE5NPN0=\",\"4cbc96099a6467ce002461f10549b48"
                        + "98265ebe6188b45efacc44293516e62c4\"]",
                """
                        import { createHmac, createSecretKey } from "crypto";
                        const key = Buffer.alloc(100, 1);
                        return JSON.stringify([...["sha1", "sha256", "sha512", "sha3-256", "md5"].map((name) =>
                            createHmac(name, key).update("data").digest("hex")),
                            createHmac("sha256", "key").update("The quick brown fox jumps over the lazy dog").digest("hex"),
                            createHmac("sha256", createSecretKey(Buffer.from("key"))).update("x").digest("base64"),
                            createHmac("sha256", "").update("x").digest("hex")]);
                        """);
    }

    @Test
    public void test_pbkdf2_matches_known_answers() {
        assertRun(
                "[\"0c60c80f961f0e71f3a9b524af6012062fe037a6\",\"4b007901b765489abead49d92"
                        + "6f721d065a429c1\",\"26KVbV2PBebwbclzLKYDfTKk/Lzd5LNeYllLYy0FknWkYStprShw"
                        + "Ow==\",\"f7ce0b653d2d72a4\"]",
                """
                        import { pbkdf2Sync } from "crypto";
                        return JSON.stringify([pbkdf2Sync("password", "salt", 1, 20, "sha1").toString("hex"),
                            pbkdf2Sync("password", "salt", 4096, 20, "sha1").toString("hex"),
                            pbkdf2Sync("pw", "salt", 1000, 40, "sha512").toString("base64"), pbkdf2Sync("", "", 1, 8, "sha256").toString("hex")]);
                        """);
    }

    @Test
    public void test_scrypt_matches_the_rfc_vectors_and_node_defaults() {
        assertRun("[\"77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442fcd0"
                + "069ded0948f8326a753a0fc81f17e8d3e0fb2e0d3628cf35e20c38d18906\",\"fdbabe1"
                + "c9d3472007856e7190d01e9fe7c6ad7cbc8237830e77376634b3731622eaf30d92e22a"
                + "3886ff109279d9830dac727afb94a83ee6d8360cbdfa2cc0640\",\"c0b515908e61334c"
                + "ae6d6003c00be60e2e675878c9ac8ba282e1d70c335d3012\",\"9217ed4e67e55719c23" + "caf603e6dcfd8\"]",
                """
                        import { scryptSync } from "crypto";
                        return JSON.stringify([scryptSync("", "", 64, { N: 16, r: 1, p: 1 }).toString("hex"),
                            scryptSync("password", "NaCl", 64, { N: 1024, r: 8, p: 16 }).toString("hex"),
                            scryptSync("pw", "salt", 32).toString("hex"), scryptSync("pw", "salt", 16, { cost: 256, blockSize: 4,
                                parallelization: 2 }).toString("hex")]);
                        """);
    }

    @Test
    public void test_scrypt_refuses_invalid_parameters() {
        assertRun(
                "[\"ERR_CRYPTO_INVALID_SCRYPT_PARAMS\",\"ERR_CRYPTO_INVALID_SCRYPT_PARAMS\""
                        + ",\"none\",\"ERR_CRYPTO_INVALID_SCRYPT_PARAMS\",\"none\"]",
                """
                        import { scryptSync } from "crypto";
                        const failures = [];
                        for (const options of [{ N: 3 }, { N: 1 }, { r: 0 }, { N: 2 ** 16, r: 8, maxmem: 1024 }, { p: 0 }]) {
                            try { scryptSync("a", "b", 8, options); failures.push("none"); } catch (error) { failures.push(error.code); }
                        }
                        return JSON.stringify(failures);
                        """);
    }

    @Test
    public void test_hkdf_matches_the_rfc_vector_and_returns_an_array_buffer() {
        assertRun(
                "[true,\"3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5b"
                        + "f34007208d5b887185865\",\"3a602ee52593d4f927d57495b18ea66a5f4cf7dfdb1a7d"
                        + "daf22459db5d3da2945996e622e2e15e5411f98dabe17d18d06bb4f5e84861697035e4"
                        + "5f734cc6425e2accc5705b2c86033b7875bfaf11c1144397e7313fbf7703644a473e86"
                        + "601ccfa0484029\",\"02b0929a9d46e923\"]",
                """
                        import { hkdfSync, createSecretKey } from "crypto";
                        const ikm = Buffer.from("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b", "hex");
                        const okm = hkdfSync("sha256", ikm, Buffer.from("000102030405060708090a0b0c", "hex"),
                            Buffer.from("f0f1f2f3f4f5f6f7f8f9", "hex"), 42);
                        return JSON.stringify([okm instanceof ArrayBuffer, Buffer.from(okm).toString("hex"),
                            Buffer.from(hkdfSync("sha512", "ikm", "", "info", 100)).toString("hex"),
                            Buffer.from(hkdfSync("sha256", createSecretKey(Buffer.from("k")), "s", "i", 8)).toString("hex")]);
                        """);
    }

    @Test
    public void test_kdf_callbacks_run_later_with_the_result() {
        assertRun(
                "[[null,\"9f1f8695838e682c1689750f45a69fb9\"],[null,\"6f4ad8c78ec365c0\"],["
                        + "null,\"02b0929a\"],\"ERR_CRYPTO_INVALID_SCRYPT_PARAMS\",[\"sync\",\"scrypt\"]]",
                """
                        import crypto from "crypto";
                        const order = [];
                        const scrypt = new Promise((resolve) => crypto.scrypt("pw", "salt", 16, { N: 1024 }, (error, key) => {
                            order.push("scrypt");
                            resolve([error, key.toString("hex")]);
                        }));
                        const pbkdf2 = new Promise((resolve) => crypto.pbkdf2("pw", "salt", 1, 8, "sha256", (error, key) =>
                            resolve([error, key.toString("hex")])));
                        const hkdf = new Promise((resolve) => crypto.hkdf("sha256", "k", "s", "i", 4, (error, key) =>
                            resolve([error, Buffer.from(key).toString("hex")])));
                        let failed;
                        try { crypto.scrypt("pw", "salt", 8, { N: 3 }, () => {}); } catch (error) { failed = error.code; }
                        order.push("sync");
                        return JSON.stringify([await scrypt, await pbkdf2, await hkdf, failed, order]);
                        """);
    }

    @Test
    public void test_random_helpers_fill_and_bound_their_output() {
        assertRun(
                "[70000,true,true,true,true,[null,4],true,2,[\"ERR_OUT_OF_RANGE\",\"ERR_OU"
                        + "T_OF_RANGE\",\"ERR_INVALID_ARG_TYPE\",\"ERR_OUT_OF_RANGE\"]]",
                """
                        import crypto from "crypto";
                        const filled = crypto.randomFillSync(Buffer.alloc(70000), 10, 20);
                        const ints = Array.from({ length: 200 }, () => crypto.randomInt(3, 7));
                        const async = await new Promise((resolve) => crypto.randomBytes(4, (error, bytes) => resolve([error, bytes.length])));
                        const failures = [];
                        for (const attempt of [() => crypto.randomBytes(-1), () => crypto.randomInt(5, 5), () => crypto.randomBytes("1"),
                            () => crypto.randomFillSync(Buffer.alloc(4), 5)]) {
                            try { attempt(); failures.push("none"); } catch (error) { failures.push(error.code); }
                        }
                        return JSON.stringify([crypto.randomBytes(70000).length, filled.subarray(0, 10).every((b) => b === 0),
                            filled.subarray(30).every((b) => b === 0), ints.every((n) => n >= 3 && n < 7), new Set(ints).size === 4,
                            async, /^[0-9a-f-]{36}$/.test(crypto.randomUUID()), crypto.getRandomValues(new Uint32Array(2)).length,
                            failures]);
                        """);
    }

    @Test
    public void test_timing_safe_equal_compares_equal_length_buffers() {
        assertRun("[true,false,true,\"ERR_CRYPTO_TIMING_SAFE_EQUAL_LENGTH\"]",
                """
                        import { timingSafeEqual } from "crypto";
                        let failure;
                        try { timingSafeEqual(Buffer.alloc(1), Buffer.alloc(2)); } catch (error) { failure = error.code; }
                        return JSON.stringify([timingSafeEqual(Buffer.from("ab"), Buffer.from("ab")),
                            timingSafeEqual(Buffer.from("ab"), Buffer.from("ac")), timingSafeEqual(new Uint8Array(0), new Uint8Array(0)),
                            failure]);
                        """);
    }

    @Test
    public void test_listings_and_web_crypto_aliases() {
        assertRun("[true,true,true,true,true]",
                """
                        import nodeCrypto from "crypto";
                        return JSON.stringify([nodeCrypto.getHashes().includes("sha3-256"), nodeCrypto.getCiphers().includes("aes-256-gcm"),
                            nodeCrypto.getCurves().includes("prime256v1"), nodeCrypto.webcrypto === globalThis.crypto,
                            nodeCrypto.subtle === globalThis.crypto.subtle]);
                        """);
    }
}
