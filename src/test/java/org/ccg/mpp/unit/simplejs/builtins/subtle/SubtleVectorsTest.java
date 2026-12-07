package org.ccg.mpp.unit.simplejs.builtins.subtle;

import static org.ccg.mpp.unit.simplejs.builtins.subtle.SubtleScripts.assertRun;

import org.junit.jupiter.api.Test;

public class SubtleVectorsTest {

    @Test
    public void test_digests_match_fips_180() {
        assertRun("a9993e364706816aba3e25717850c26c9cd0d89d|"
                + "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad|"
                + "cb00753f45a35e8bb5a03d699ac65007272c32ab0eded1631a8b605a43ff5bed8086072ba1e7cc2358baeca134c825a7|"
                + "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd"
                + "454d4423643ce80e2a9ac94fa54ca49f", """
                        const out = [];
                        for (const name of ['SHA-1', 'sha-256', 'SHA-384', { name: 'SHA-512' }]) {
                            out.push(hex(await s.digest(name, te.encode('abc'))));
                        }
                        return out.join('|');""");
    }

    @Test
    public void test_hmac_matches_rfc_4231() {
        assertRun("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843|true|false|32", """
                const key = await s.importKey('raw', te.encode('Jefe'), { name: 'HMAC', hash: 'SHA-256' }, true,
                    ['sign', 'verify']);
                const data = te.encode('what do ya want for nothing?');
                const mac = await s.sign('HMAC', key, data);
                return [hex(mac), await s.verify('HMAC', key, mac, data),
                    await s.verify('HMAC', key, new Uint8Array(32), data), key.algorithm.length].join('|');""");
    }

    @Test
    public void test_hkdf_and_pbkdf2_match_rfc_5869_and_rfc_6070() {
        assertRun(
                "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865|"
                        + "0c60c80f961f0e71f3a9b524af6012062fe037a6|4b007901b765489abead49d926f721d065a429c1",
                """
                        const ikm = await s.importKey('raw', new Uint8Array(22).fill(11), 'HKDF', false, ['deriveBits']);
                        const hkdf = await s.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt: unhex('000102030405060708090a0b0c'),
                            info: unhex('f0f1f2f3f4f5f6f7f8f9') }, ikm, 336);
                        const pw = await s.importKey('raw', te.encode('password'), 'PBKDF2', false, ['deriveBits']);
                        const one = await s.deriveBits({ name: 'PBKDF2', hash: 'SHA-1', salt: te.encode('salt'), iterations: 1 },
                            pw, 160);
                        const many = await s.deriveBits({ name: 'PBKDF2', hash: 'SHA-1', salt: te.encode('salt'),
                            iterations: 4096 }, pw, 160);
                        return [hex(hkdf), hex(one), hex(many)].join('|');""");
    }

    @Test
    public void test_ed25519_and_x25519_match_rfc_8032_and_rfc_7748() {
        assertRun(
                "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd2"
                        + "5bf5f0595bbe24655141438e7a100b|true|11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo|"
                        + "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742|"
                        + "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a",
                """
                        const secret = unhex('9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60');
                        const publicBytes = unhex('d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a');
                        const signer = await s.importKey('jwk', { kty: 'OKP', crv: 'Ed25519', d: b64u(secret),
                            x: b64u(publicBytes) }, 'Ed25519', true, ['sign']);
                        const signature = await s.sign('Ed25519', signer, new Uint8Array(0));
                        const verifier = await s.importKey('raw', publicBytes, 'Ed25519', true, ['verify']);
                        const fromPkcs8 = await s.importKey('pkcs8', await s.exportKey('pkcs8', signer), 'Ed25519', true, ['sign']);
                        const alice = await s.importKey('pkcs8', unhex('302e020100300506032b656e04220420'
                            + '77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a'), 'X25519', true, ['deriveBits']);
                        const bob = await s.importKey('raw', unhex('de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f'),
                            'X25519', true, []);
                        return [hex(signature), await s.verify('Ed25519', verifier, signature, new Uint8Array(0)),
                            (await s.exportKey('jwk', fromPkcs8)).x,
                            hex(await s.deriveBits({ name: 'X25519', public: bob }, alice, 256)),
                            hex(fromB64u((await s.exportKey('jwk', alice)).x))].join('|');""");
    }

    @Test
    public void test_aes_modes_match_nist_and_rfc_3394() {
        assertRun(
                "58e2fccefa7e3061367f1d57a4e7455a|874d6191b620e3261bef6864990db6ce|7649abac8119b246cee98e9b12e9197d|"
                        + "1fa68b0a8112b447aef34bd8fb5a7b829d3e862371d2cfe5",
                """
                        const zero = await s.importKey('raw', new Uint8Array(16), 'AES-GCM', false, ['encrypt']);
                        const gcm = await s.encrypt({ name: 'AES-GCM', iv: new Uint8Array(12) }, zero, new Uint8Array(0));
                        const nistKey = unhex('2b7e151628aed2a6abf7158809cf4f3c');
                        const ctrKey = await s.importKey('raw', nistKey, 'AES-CTR', false, ['encrypt']);
                        const ctr = await s.encrypt({ name: 'AES-CTR', counter: unhex('f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff'),
                            length: 64 }, ctrKey, unhex('6bc1bee22e409f96e93d7e117393172a'));
                        const cbcKey = await s.importKey('raw', nistKey, 'AES-CBC', false, ['encrypt']);
                        const cbc = await s.encrypt({ name: 'AES-CBC', iv: unhex('000102030405060708090a0b0c0d0e0f') }, cbcKey,
                            unhex('6bc1bee22e409f96e93d7e117393172a'));
                        const kek = await s.importKey('raw', unhex('000102030405060708090a0b0c0d0e0f'), 'AES-KW', false,
                            ['wrapKey']);
                        const inner = await s.importKey('raw', unhex('00112233445566778899aabbccddeeff'), 'AES-GCM', true,
                            ['encrypt']);
                        const wrapped = await s.wrapKey('raw', inner, kek, 'AES-KW');
                        return [hex(gcm), hex(ctr), hex(cbc).slice(0, 32), hex(wrapped)].join('|');""");
    }

    @Test
    public void test_an_rfc_7515_es256_jws_verifies_with_its_jwk() {
        assertRun("true|false",
                """
                        const key = await s.importKey('jwk', { kty: 'EC', crv: 'P-256',
                            x: 'f83OJ3D2xF1Bg8vub9tLe1gHMzV76e8Tus9uPHvRVEU', y: 'x_FEzRu9m36HLN_tue659LNpXW6pCyStikYjKIWI5a0' },
                            { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
                        const input = te.encode('eyJhbGciOiJFUzI1NiJ9.eyJpc3MiOiJqb2UiLA0KICJleHAiOjEzMDA4MTkzODAsDQogImh0dHA6Ly9leG'
                            + 'FtcGxlLmNvbS9pc19yb290Ijp0cnVlfQ');
                        const signature = fromB64u('DtEhU3ljbEg8L38VWAfUAqOyKAM6-Xx-F4GawxaepmXFCgfTjDxw5djxLa8ISlSApmWQxfKTUJqP'
                            + 'P3-Kg6NU1Q');
                        const ok = await s.verify({ name: 'ECDSA', hash: 'SHA-256' }, key, signature, input);
                        signature[0] ^= 1;
                        return [ok, await s.verify({ name: 'ECDSA', hash: 'SHA-256' }, key, signature, input)].join('|');""");
    }
}
