package org.ccg.mpp.unit.simplejs.builtins.subtle;

import static org.ccg.mpp.unit.simplejs.builtins.subtle.SubtleScripts.assertRun;

import org.junit.jupiter.api.Test;

public class SubtleOperationsTest {

    @Test
    public void test_rsa_pss_and_oaep_round_trip() {
        assertRun("true|false|secret|OperationError",
                """
                        const pss = await s.generateKey({ name: 'RSA-PSS', modulusLength: 2048,
                            publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-384' }, false, ['sign', 'verify']);
                        const data = te.encode('m');
                        const signature = await s.sign({ name: 'RSA-PSS', saltLength: 48 }, pss.privateKey, data);
                        const oaep = await s.generateKey({ name: 'RSA-OAEP', modulusLength: 2048,
                            publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, false, ['encrypt', 'decrypt']);
                        const label = te.encode('l');
                        const sealed = await s.encrypt({ name: 'RSA-OAEP', label }, oaep.publicKey, te.encode('secret'));
                        return [await s.verify({ name: 'RSA-PSS', saltLength: 48 }, pss.publicKey, signature, data),
                            await s.verify({ name: 'RSA-PSS', saltLength: 48 }, pss.publicKey, signature, te.encode('n')),
                            td.decode(await s.decrypt({ name: 'RSA-OAEP', label }, oaep.privateKey, sealed)),
                            await failure(() => s.decrypt({ name: 'RSA-OAEP', label: te.encode('x') }, oaep.privateKey, sealed))]
                            .join('|');""");
    }

    @Test
    public void test_ecdh_and_x25519_agree_and_truncate() {
        assertRun("true|true|8|true|InvalidAccessError|OperationError",
                """
                        const a = await s.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
                        const b = await s.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
                        const ab = hex(await s.deriveBits({ name: 'ECDH', public: b.publicKey }, a.privateKey, null));
                        const ba = hex(await s.deriveBits({ name: 'ECDH', public: a.publicKey }, b.privateKey, 256));
                        const x = await s.generateKey('X25519', false, ['deriveBits']);
                        const y = await s.generateKey('X25519', false, ['deriveBits']);
                        const xy = await s.deriveBits({ name: 'X25519', public: y.publicKey }, x.privateKey, 256);
                        const yx = await s.deriveBits({ name: 'X25519', public: x.publicKey }, y.privateKey, 256);
                        const short = new Uint8Array(await s.deriveBits({ name: 'ECDH', public: b.publicKey }, a.privateKey, 59));
                        const other = await s.generateKey({ name: 'ECDH', namedCurve: 'P-384' }, false, ['deriveBits']);
                        return [ab === ba, hex(xy) === hex(yx), short.length, (short[7] & 0x1f) === 0,
                            await failure(() => s.deriveBits({ name: 'ECDH', public: other.publicKey }, a.privateKey, 256)),
                            await failure(() => s.deriveBits({ name: 'ECDH', public: b.publicKey }, a.privateKey, 1024))]
                            .join('|');""");
    }

    @Test
    public void test_aes_cbc_ctr_and_gcm_round_trip_and_reject_tampering() {
        assertRun("cbc text|ctr text|gcm text|OperationError|OperationError|OperationError|OperationError",
                """
                        const cbc = await s.generateKey({ name: 'AES-CBC', length: 192 }, false, ['encrypt', 'decrypt']);
                        const iv = crypto.getRandomValues(new Uint8Array(16));
                        const ctr = await s.generateKey({ name: 'AES-CTR', length: 128 }, false, ['encrypt', 'decrypt']);
                        const counter = new Uint8Array(16).fill(255);
                        const gcm = await s.generateKey({ name: 'AES-GCM', length: 128 }, false, ['encrypt', 'decrypt']);
                        const gcmParams = { name: 'AES-GCM', iv: new Uint8Array(12), additionalData: te.encode('a'), tagLength: 96 };
                        const sealed = new Uint8Array(await s.encrypt(gcmParams, gcm, te.encode('gcm text')));
                        const results = [
                            td.decode(await s.decrypt({ name: 'AES-CBC', iv }, cbc,
                                await s.encrypt({ name: 'AES-CBC', iv }, cbc, te.encode('cbc text')))),
                            td.decode(await s.decrypt({ name: 'AES-CTR', counter, length: 4 }, ctr,
                                await s.encrypt({ name: 'AES-CTR', counter, length: 4 }, ctr, te.encode('ctr text')))),
                            td.decode(await s.decrypt(gcmParams, gcm, sealed))];
                        sealed[0] ^= 1;
                        results.push(await failure(() => s.decrypt(gcmParams, gcm, sealed)));
                        results.push(await failure(() => s.encrypt({ name: 'AES-CTR', counter, length: 1 }, ctr,
                            new Uint8Array(48))));
                        results.push(await failure(() => s.encrypt({ name: 'AES-CBC', iv: new Uint8Array(8) }, cbc,
                            new Uint8Array(1))));
                        results.push(await failure(() => s.encrypt({ ...gcmParams, tagLength: 100 }, gcm, new Uint8Array(1))));
                        return results.join('|');""");
    }

    @Test
    public void test_wrap_unwrap_and_derive_key() {
        assertRun(
                "true|true|{\"name\":\"AES-GCM\",\"length\":256}|encrypt|true|{\"name\":\"HMAC\",\"hash\":"
                        + "{\"name\":\"SHA-256\"},\"length\":512}|OperationError",
                """
                        const inner = await s.generateKey({ name: 'AES-CBC', length: 256 }, true, ['encrypt', 'decrypt']);
                        const kek = await s.generateKey({ name: 'AES-KW', length: 192 }, false, ['wrapKey', 'unwrapKey']);
                        const wrapped = await s.wrapKey('raw', inner, kek, 'AES-KW');
                        const unwrapped = await s.unwrapKey('raw', wrapped, kek, 'AES-KW', 'AES-CBC', true, ['decrypt']);
                        const signer = await s.generateKey({ name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign', 'verify']);
                        const gcmKek = await s.generateKey({ name: 'AES-GCM', length: 128 }, false, ['wrapKey', 'unwrapKey']);
                        const iv = new Uint8Array(12);
                        const jwkWrapped = await s.wrapKey('jwk', signer.privateKey, gcmKek, { name: 'AES-GCM', iv });
                        const restored = await s.unwrapKey('jwk', jwkWrapped, gcmKek, { name: 'AES-GCM', iv },
                            { name: 'ECDSA', namedCurve: 'P-256' }, false, ['sign']);
                        const signature = await s.sign({ name: 'ECDSA', hash: 'SHA-256' }, restored, te.encode('m'));
                        const pw = await s.importKey('raw', te.encode('pw'), 'PBKDF2', false, ['deriveKey']);
                        const derived = await s.deriveKey({ name: 'PBKDF2', salt: te.encode('s'), iterations: 1000,
                            hash: 'SHA-256' }, pw, { name: 'AES-GCM', length: 256 }, true, ['encrypt']);
                        const ikm = await s.importKey('raw', new Uint8Array(32), 'HKDF', false, ['deriveKey']);
                        const mac = await s.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0),
                            info: new Uint8Array(0) }, ikm, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
                        return [hex(await s.exportKey('raw', unwrapped)) === hex(await s.exportKey('raw', inner)),
                            await s.verify({ name: 'ECDSA', hash: 'SHA-256' }, signer.publicKey, signature, te.encode('m')),
                            JSON.stringify(derived.algorithm), derived.usages.join(),
                            (await s.exportKey('raw', derived)).byteLength === 32, JSON.stringify(mac.algorithm),
                            await failure(() => s.deriveKey({ name: 'PBKDF2', salt: te.encode('s'), iterations: 0,
                                hash: 'SHA-256' }, pw, { name: 'AES-GCM', length: 256 }, true, ['encrypt']))].join('|');""");
    }

    @Test
    public void test_operations_check_the_key_algorithm_and_usage() {
        assertRun("InvalidAccessError,InvalidAccessError,InvalidAccessError,TypeError,NotSupportedError,OperationError",
                """
                        const aes = await s.generateKey({ name: 'AES-GCM', length: 128 }, false, ['encrypt']);
                        const hmac = await s.generateKey({ name: 'HMAC', hash: 'SHA-256' }, false, ['verify']);
                        return [
                            await failure(() => s.sign('HMAC', aes, new Uint8Array(1))),
                            await failure(() => s.sign('HMAC', hmac, new Uint8Array(1))),
                            await failure(() => s.decrypt({ name: 'AES-GCM', iv: new Uint8Array(12) }, aes,
                                new Uint8Array(16))),
                            await failure(() => s.encrypt({ name: 'AES-GCM' }, aes, new Uint8Array(1))),
                            await failure(() => s.encrypt('AES-KW', aes, new Uint8Array(1))),
                            await failure(() => s.generateKey({ name: 'RSA-OAEP', modulusLength: 8192,
                                publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['encrypt']))
                        ].join();""");
    }

    @Test
    public void test_legacy_sign_and_verify_take_jwks_and_crypto_keys() {
        assertRun("true|true|true|true|TypeError|TypeError",
                """
                        const rsa = await s.generateKey({ name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048,
                            publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-256' }, true, ['sign', 'verify']);
                        const data = te.encode('payload');
                        const fromSubtle = new Uint8Array(await s.sign('RSASSA-PKCS1-v1_5', rsa.privateKey, data));
                        const publicJwk = await s.exportKey('jwk', rsa.publicKey);
                        const privateJwk = await s.exportKey('jwk', rsa.privateKey);
                        const ed = await s.generateKey('Ed25519', true, ['sign', 'verify']);
                        const edJwk = await s.exportKey('jwk', ed.publicKey);
                        const errors = [];
                        for (const f of [() => crypto.sign('RS256', publicJwk, data), () => crypto.verify('RS256', 5, data, '00')]) {
                            try { f(); errors.push('none'); } catch (e) { errors.push(e.name); }
                        }
                        return [crypto.verify('RS256', publicJwk, data, fromSubtle),
                            crypto.verify('RS256', rsa.publicKey, data, crypto.sign('RS256', privateJwk, data)),
                            crypto.verify('EdDSA', edJwk, data, crypto.sign('Ed25519', ed.privateKey, data, 'base64url'),
                                'base64url'),
                            await s.verify('Ed25519', ed.publicKey, crypto.sign('EdDSA', ed.privateKey, data, 'buffer'), data),
                            ...errors].join('|');""");
    }
}
