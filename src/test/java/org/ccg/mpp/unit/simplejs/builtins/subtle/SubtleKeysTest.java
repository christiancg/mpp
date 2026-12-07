package org.ccg.mpp.unit.simplejs.builtins.subtle;

import static org.ccg.mpp.unit.simplejs.builtins.subtle.SubtleScripts.assertRun;

import org.junit.jupiter.api.Test;

public class SubtleKeysTest {

    @Test
    public void test_generated_rsa_pairs_round_trip_through_every_format() {
        assertRun(
                """
                        {"name":"RSASSA-PKCS1-v1_5","modulusLength":2048,"publicExponent":{"0":1,"1":0,"2":1},"hash":{"name":"SHA-256"}}\
                        |public|private|true|false|verify|sign|RSA|RS256|AQAB|true|true|true""",
                """
                        const pair = await s.generateKey({ name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048,
                            publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, false, ['sign', 'verify']);
                        const data = te.encode('payload');
                        const signature = await s.sign('RSASSA-PKCS1-v1_5', pair.privateKey, data);
                        const jwk = await s.exportKey('jwk', pair.publicKey);
                        const fromJwk = await s.importKey('jwk', jwk, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, true,
                            ['verify']);
                        const fromSpki = await s.importKey('spki', await s.exportKey('spki', pair.publicKey),
                            { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, true, ['verify']);
                        return [JSON.stringify(pair.privateKey.algorithm), pair.publicKey.type, pair.privateKey.type,
                            pair.publicKey.extractable, pair.privateKey.extractable, pair.publicKey.usages.join(),
                            pair.privateKey.usages.join(), jwk.kty, jwk.alg, jwk.e,
                            await s.verify('RSASSA-PKCS1-v1_5', fromJwk, signature, data),
                            await s.verify('RSASSA-PKCS1-v1_5', fromSpki, signature, data),
                            pair.publicKey.algorithm === pair.publicKey.algorithm].join('|');""");
    }

    @Test
    public void test_ec_keys_export_raw_jwk_and_recover_the_public_half_from_pkcs8() {
        assertRun("P-384|64|97|true|true|P-521|true", """
                const pair = await s.generateKey({ name: 'ECDH', namedCurve: 'P-384' }, true, ['deriveBits']);
                const jwk = await s.exportKey('jwk', pair.privateKey);
                const raw = await s.exportKey('raw', pair.publicKey);
                const recovered = await s.exportKey('jwk', await s.importKey('pkcs8',
                    await s.exportKey('pkcs8', pair.privateKey), { name: 'ECDH', namedCurve: 'P-384' }, true,
                    ['deriveBits']));
                const fromRaw = await s.exportKey('jwk', await s.importKey('raw', raw,
                    { name: 'ECDH', namedCurve: 'P-384' }, true, []));
                const ecdsa = await s.generateKey({ name: 'ECDSA', namedCurve: 'P-521' }, true, ['sign', 'verify']);
                const signature = await s.sign({ name: 'ECDSA', hash: 'SHA-512' }, ecdsa.privateKey, te.encode('m'));
                return [jwk.crv, jwk.d.length, raw.byteLength, recovered.x === jwk.x && recovered.y === jwk.y,
                    fromRaw.x === jwk.x, ecdsa.publicKey.algorithm.namedCurve,
                    await s.verify({ name: 'ECDSA', hash: 'SHA-512' }, ecdsa.publicKey, signature, te.encode('m'))]
                    .join('|');""");
    }

    @Test
    public void test_compressed_ec_points_are_accepted() {
        assertRun("true", """
                const pair = await s.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
                const raw = new Uint8Array(await s.exportKey('raw', pair.publicKey));
                const compressed = new Uint8Array(33);
                compressed[0] = 2 + (raw[64] & 1);
                compressed.set(raw.subarray(1, 33), 1);
                const imported = await s.importKey('raw', compressed, { name: 'ECDSA', namedCurve: 'P-256' }, true,
                    ['verify']);
                return String(hex(await s.exportKey('raw', imported)) === hex(raw));""");
    }

    @Test
    public void test_secret_keys_hmac_aes_and_okp_generation() {
        assertRun(
                """
                        {"name":"HMAC","hash":{"name":"SHA-512"},"length":1024}|128|{"name":"AES-GCM","length":256}|oct|A256GCM|\
                        Ed25519|Ed25519|X25519|deriveKey,deriveBits""",
                """
                        const hmac = await s.generateKey({ name: 'HMAC', hash: 'SHA-512' }, true, ['sign']);
                        const aes = await s.generateKey({ name: 'AES-GCM', length: 256 }, true, ['encrypt', 'decrypt']);
                        const aesJwk = await s.exportKey('jwk', aes);
                        const ed = await s.generateKey('Ed25519', true, ['sign', 'verify']);
                        const x = await s.generateKey({ name: 'X25519' }, false, ['deriveKey', 'deriveBits']);
                        return [JSON.stringify(hmac.algorithm), (await s.exportKey('raw', hmac)).byteLength,
                            JSON.stringify(aes.algorithm), aesJwk.kty, aesJwk.alg, (await s.exportKey('jwk', ed.privateKey)).crv,
                            ed.publicKey.algorithm.name, x.publicKey.algorithm.name, x.privateKey.usages.join()].join('|');""");
    }

    @Test
    public void test_jwk_import_checks_kty_alg_use_key_ops_and_ext() {
        assertRun("DataError,DataError,DataError,DataError,DataError,DataError,DataError,TypeError,NotSupportedError",
                """
                        const k = b64u(new Uint8Array(32));
                        return [
                            await failure(() => s.importKey('jwk', { kty: 'EC', k }, 'AES-GCM', true, ['encrypt'])),
                            await failure(() => s.importKey('jwk', { kty: 'oct', k, alg: 'A128GCM' }, 'AES-GCM', true,
                                ['encrypt'])),
                            await failure(() => s.importKey('jwk', { kty: 'oct', k, use: 'sig' }, 'AES-GCM', true,
                                ['encrypt'])),
                            await failure(() => s.importKey('jwk', { kty: 'oct', k, key_ops: ['decrypt'] }, 'AES-GCM',
                                true, ['encrypt'])),
                            await failure(() => s.importKey('jwk', { kty: 'oct', k, ext: false }, 'AES-GCM', true,
                                ['encrypt'])),
                            await failure(() => s.importKey('jwk', { kty: 'oct', k: '!!' }, 'AES-GCM', true, ['encrypt'])),
                            await failure(() => s.importKey('jwk', { kty: 'EC', crv: 'P-256', x: k, y: k },
                                { name: 'ECDSA', namedCurve: 'P-256' }, true, ['verify'])),
                            await failure(() => s.importKey('jwk', { crv: 'P-256' }, 'AES-GCM', true, ['encrypt'])),
                            await failure(() => s.importKey('jwk', { kty: 'oct', k }, 'PBKDF2', false, ['deriveBits']))
                        ].join();""");
    }

    @Test
    public void test_usages_extractability_and_formats_are_enforced() {
        assertRun(
                "SyntaxError,SyntaxError,SyntaxError,InvalidAccessError,InvalidAccessError,InvalidAccessError,"
                        + "NotSupportedError,TypeError,TypeError,DataError,SyntaxError",
                """
                        const aes = await s.importKey('raw', new Uint8Array(16), 'AES-GCM', false, ['encrypt']);
                        const pair = await s.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
                        return [
                            await failure(() => s.importKey('raw', new Uint8Array(16), 'AES-GCM', true, ['sign'])),
                            await failure(() => s.generateKey({ name: 'AES-GCM', length: 128 }, true, [])),
                            await failure(() => s.importKey('raw', te.encode('pw'), 'PBKDF2', true, ['deriveBits'])),
                            await failure(() => s.exportKey('raw', aes)),
                            await failure(() => s.exportKey('raw', pair.privateKey)),
                            await failure(() => s.exportKey('spki', pair.privateKey)),
                            await failure(() => s.importKey('raw', new Uint8Array(16), 'RSA-OAEP', true, ['encrypt'])),
                            await failure(() => s.importKey('der', new Uint8Array(16), 'AES-GCM', true, ['encrypt'])),
                            await failure(() => s.importKey('raw', new Uint8Array(16), 'AES-GCM', true, ['fly'])),
                            await failure(() => s.importKey('spki', new Uint8Array(16), { name: 'ECDSA', namedCurve: 'P-256' },
                                true, ['verify'])),
                            await failure(() => s.generateKey('Ed25519', true, ['encrypt']))
                        ].join();""");
    }

    @Test
    public void test_crypto_key_and_subtle_crypto_object_model() {
        assertRun(
                "TypeError|TypeError|[object CryptoKey]|[object SubtleCrypto]|true|true|TypeError|"
                        + "type,extractable,algorithm,usages",
                """
                        const key = await s.generateKey({ name: 'AES-CBC', length: 128 }, true, ['encrypt']);
                        let ctor = 'none';
                        try { new CryptoKey(); } catch (e) { ctor = e.name; }
                        let subtleCtor = 'none';
                        try { new SubtleCrypto(); } catch (e) { subtleCtor = e.name; }
                        const detached = s.digest;
                        return [ctor, subtleCtor, Object.prototype.toString.call(key),
                            Object.prototype.toString.call(crypto.subtle), crypto.subtle instanceof SubtleCrypto,
                            key instanceof CryptoKey, await failure(() => detached('SHA-256', new Uint8Array(1))),
                            Object.keys(CryptoKey.prototype).join()].join('|');""");
    }
}
