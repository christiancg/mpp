package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeCryptoKeysTest {
    @Test
    public void test_pem_keys_report_their_type_and_details() {
        assertRun(
                "[\"private\",\"rsa\",1024,\"65537\",\"public\",\"ec\",{\"namedCurve\":\"prime256v1\""
                        + "},\"public\",\"[object KeyObject]\"]",
                """
                        import { createPrivateKey, createPublicKey } from "crypto";
                        const EC = `-----BEGIN EC PRIVATE KEY-----
                        MHcCAQEEINjjVplF7oLeYlXJjbV06S5HSDqMlsmeDbi48azBqGiZoAoGCCqGSM49
                        AwEHoUQDQgAE39x99lAXFLGi+AzB+8EPEEphDUJ/4UyQCiiTRce+bDDd7usiY6M8
                        29jMu5mA+jB/AO2d+QemdwtoWMRHAPPmbw==
                        -----END EC PRIVATE KEY-----`;
                        const RSA = `-----BEGIN RSA PRIVATE KEY-----
                        MIICXAIBAAKBgQDXQDFsCaL0dF4MeET0d/bTbstVmg8NLgaw+rKmd/oLibiK83cV
                        kxesnMvOyH2v407olQD65yB9kvlGbCUU8ypYt5CvemMdHgwpOAvN9tOSkHBXsdTD
                        jAnr25rBBinXMtJLt6EY8dpyKBwEDy2nOCg7bHjRDns833GupTz5T9oxAQIDAQAB
                        AoGASvuzu70HpTy8Xn+vFbKMq07XSnSmdaLo9dH/VfpJgqdxQAZcH4nkH19nqBsz
                        nYgDvwXZF45YRSZj6+JUcJ3cy/MU+Dn3uhTiEsS12dXr/i4L2rAdtGUvMlgiiLps
                        h5qoWyR5qIg5ITYj/neU7aZb4ANhazthIuv/aqDpDk57xDkCQQD6KiGbZkz3cWUu
                        L4q39YgnJXiAqV2OeQ85Iq9n6VcV63sAilJaPtpFVd1Z6Bm/8HUrgYh2skokC3C/
                        1734DkDXAkEA3EWShnhcYLATMhv4ekzCgtYFVxDt4ssE9xjnJ2Bvhru8aOaXkJ1N
                        114m7+bUxZhW3nl8WDlHoGTYJI1oHJbp5wJBAJsaLhYEWmn8Y2g8T7x4vf7Pa6QR
                        3hCsnDSnfatmb/kGNBAEssSDPZ9JemD416Y6dtsPh8VYC0HH2hMHtx+p7qcCQCrC
                        TqlP4A7c3z0Q9PE4yWGAjlTScnteEb6t1OFt9PhgpThv2ug1wRCXtFNJqfAZnHNf
                        feXaaK8YJGUkFhvGp+0CQAxUoLbQCLA9YoS96FrXZoY/R4xQKi0R2MDXFP5KeNS0
                        YWe01F5dKcyuuvJwabqLRKJiqlt6oEshEWLjDVn+oz4=
                        -----END RSA PRIVATE KEY-----`;
                        const rsa = createPrivateKey(RSA);
                        const ec = createPublicKey(EC);
                        return JSON.stringify([rsa.type, rsa.asymmetricKeyType, rsa.asymmetricKeyDetails.modulusLength,
                            String(rsa.asymmetricKeyDetails.publicExponent), ec.type, ec.asymmetricKeyType, ec.asymmetricKeyDetails,
                            createPublicKey(RSA).type, Object.prototype.toString.call(rsa)]);
                        """);
    }

    @Test
    public void test_keys_export_as_pem_der_and_jwk() {
        assertRun(
                "[\"-----BEGIN PUBLIC KEY-----\\nMIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDX"
                        + "QDFsCaL0dF4MeET0d/bTbstV\\nmg8NLgaw+rKmd/oLibiK83cVkxesnMvOyH2v407olQD6"
                        + "5yB9kvlGbCUU8ypYt5Cv\\nemMdHgwpOAvN9tOSkHBXsdTDjAnr25rBBinXMtJLt6EY8dpy"
                        + "KBwEDy2nOCg7bHjR\\nDns833GupTz5T9oxAQIDAQAB\\n-----END PUBLIC KEY-----\\n"
                        + "\",[\"EC\",\"P-256\",\"39x99lAXFLGi-AzB-8EPEEphDUJ_4UyQCiiTRce-bDA\",\"3e7rImO"
                        + "jPNvYzLuZgPowfwDtnfkHpncLaFjERwDz5m8\"],43,162,\"10AxbAmi9HReDHhE\",634]",
                """
                        import { createPrivateKey, createPublicKey } from "crypto";
                        const EC = `-----BEGIN EC PRIVATE KEY-----
                        MHcCAQEEINjjVplF7oLeYlXJjbV06S5HSDqMlsmeDbi48azBqGiZoAoGCCqGSM49
                        AwEHoUQDQgAE39x99lAXFLGi+AzB+8EPEEphDUJ/4UyQCiiTRce+bDDd7usiY6M8
                        29jMu5mA+jB/AO2d+QemdwtoWMRHAPPmbw==
                        -----END EC PRIVATE KEY-----`;
                        const RSA = `-----BEGIN RSA PRIVATE KEY-----
                        MIICXAIBAAKBgQDXQDFsCaL0dF4MeET0d/bTbstVmg8NLgaw+rKmd/oLibiK83cV
                        kxesnMvOyH2v407olQD65yB9kvlGbCUU8ypYt5CvemMdHgwpOAvN9tOSkHBXsdTD
                        jAnr25rBBinXMtJLt6EY8dpyKBwEDy2nOCg7bHjRDns833GupTz5T9oxAQIDAQAB
                        AoGASvuzu70HpTy8Xn+vFbKMq07XSnSmdaLo9dH/VfpJgqdxQAZcH4nkH19nqBsz
                        nYgDvwXZF45YRSZj6+JUcJ3cy/MU+Dn3uhTiEsS12dXr/i4L2rAdtGUvMlgiiLps
                        h5qoWyR5qIg5ITYj/neU7aZb4ANhazthIuv/aqDpDk57xDkCQQD6KiGbZkz3cWUu
                        L4q39YgnJXiAqV2OeQ85Iq9n6VcV63sAilJaPtpFVd1Z6Bm/8HUrgYh2skokC3C/
                        1734DkDXAkEA3EWShnhcYLATMhv4ekzCgtYFVxDt4ssE9xjnJ2Bvhru8aOaXkJ1N
                        114m7+bUxZhW3nl8WDlHoGTYJI1oHJbp5wJBAJsaLhYEWmn8Y2g8T7x4vf7Pa6QR
                        3hCsnDSnfatmb/kGNBAEssSDPZ9JemD416Y6dtsPh8VYC0HH2hMHtx+p7qcCQCrC
                        TqlP4A7c3z0Q9PE4yWGAjlTScnteEb6t1OFt9PhgpThv2ug1wRCXtFNJqfAZnHNf
                        feXaaK8YJGUkFhvGp+0CQAxUoLbQCLA9YoS96FrXZoY/R4xQKi0R2MDXFP5KeNS0
                        YWe01F5dKcyuuvJwabqLRKJiqlt6oEshEWLjDVn+oz4=
                        -----END RSA PRIVATE KEY-----`;
                        const jwk = createPublicKey(EC).export({ format: "jwk" });
                        const privateJwk = createPrivateKey(EC).export({ format: "jwk" });
                        const der = createPublicKey(RSA).export({ type: "spki", format: "der" });
                        return JSON.stringify([createPublicKey(RSA).export({ type: "spki", format: "pem" }), [jwk.kty, jwk.crv, jwk.x, jwk.y],
                            privateJwk.d.length, der.length, createPublicKey({ key: der, format: "der", type: "spki" })
                                .export({ format: "jwk" }).n.slice(0, 16), createPrivateKey(RSA).export({ type: "pkcs8", format: "der" })
                                .length]);
                        """);
    }

    @Test
    public void test_keys_import_from_jwk_der_and_pkcs1_sec1() {
        assertRun("[true,true,true,true,true,true,true]",
                """
                        import { createPrivateKey, createPublicKey } from "crypto";
                        const EC = `-----BEGIN EC PRIVATE KEY-----
                        MHcCAQEEINjjVplF7oLeYlXJjbV06S5HSDqMlsmeDbi48azBqGiZoAoGCCqGSM49
                        AwEHoUQDQgAE39x99lAXFLGi+AzB+8EPEEphDUJ/4UyQCiiTRce+bDDd7usiY6M8
                        29jMu5mA+jB/AO2d+QemdwtoWMRHAPPmbw==
                        -----END EC PRIVATE KEY-----`;
                        const RSA = `-----BEGIN RSA PRIVATE KEY-----
                        MIICXAIBAAKBgQDXQDFsCaL0dF4MeET0d/bTbstVmg8NLgaw+rKmd/oLibiK83cV
                        kxesnMvOyH2v407olQD65yB9kvlGbCUU8ypYt5CvemMdHgwpOAvN9tOSkHBXsdTD
                        jAnr25rBBinXMtJLt6EY8dpyKBwEDy2nOCg7bHjRDns833GupTz5T9oxAQIDAQAB
                        AoGASvuzu70HpTy8Xn+vFbKMq07XSnSmdaLo9dH/VfpJgqdxQAZcH4nkH19nqBsz
                        nYgDvwXZF45YRSZj6+JUcJ3cy/MU+Dn3uhTiEsS12dXr/i4L2rAdtGUvMlgiiLps
                        h5qoWyR5qIg5ITYj/neU7aZb4ANhazthIuv/aqDpDk57xDkCQQD6KiGbZkz3cWUu
                        L4q39YgnJXiAqV2OeQ85Iq9n6VcV63sAilJaPtpFVd1Z6Bm/8HUrgYh2skokC3C/
                        1734DkDXAkEA3EWShnhcYLATMhv4ekzCgtYFVxDt4ssE9xjnJ2Bvhru8aOaXkJ1N
                        114m7+bUxZhW3nl8WDlHoGTYJI1oHJbp5wJBAJsaLhYEWmn8Y2g8T7x4vf7Pa6QR
                        3hCsnDSnfatmb/kGNBAEssSDPZ9JemD416Y6dtsPh8VYC0HH2hMHtx+p7qcCQCrC
                        TqlP4A7c3z0Q9PE4yWGAjlTScnteEb6t1OFt9PhgpThv2ug1wRCXtFNJqfAZnHNf
                        feXaaK8YJGUkFhvGp+0CQAxUoLbQCLA9YoS96FrXZoY/R4xQKi0R2MDXFP5KeNS0
                        YWe01F5dKcyuuvJwabqLRKJiqlt6oEshEWLjDVn+oz4=
                        -----END RSA PRIVATE KEY-----`;
                        const pemBody = (pem) => Buffer.from(pem.split("\\n").filter((line) => !line.startsWith("-----")).join(""),
                            "base64");
                        const fromJwk = createPrivateKey({ key: createPrivateKey(EC).export({ format: "jwk" }), format: "jwk" });
                        const pkcs1 = createPrivateKey({ key: pemBody(RSA), format: "der", type: "pkcs1" });
                        const sec1 = createPrivateKey({ key: pemBody(EC), format: "der", type: "sec1" });
                        const pkcs8 = createPrivateKey({ key: pkcs1.export({ type: "pkcs8", format: "der" }), format: "der", type: "pkcs8" });
                        const fromBytes = createPrivateKey(new TextEncoder().encode(EC));
                        const fromBuffer = createPublicKey({ key: Buffer.from(RSA), format: "pem" });
                        return JSON.stringify([fromJwk.equals(createPrivateKey(EC)), pkcs1.equals(createPrivateKey(RSA)),
                            sec1.equals(createPrivateKey(EC)), pkcs8.equals(pkcs1), createPublicKey(pkcs1).equals(createPublicKey(RSA)),
                            fromBytes.equals(createPrivateKey(EC)), fromBuffer.equals(createPublicKey(RSA))]);
                        """);
    }

    @Test
    public void test_rsa_pkcs1_signatures_are_deterministic() {
        assertRun(
                "[\"cVc4RgWDhBfIx4gqbYtG+/ZCPEu34cQpcwFnGmXg2Q5ybTWRnRx1P6/IUIE+37ukGN5Q"
                        + "SfRuUkntfFJXfK1pJ8ke//4s0PTgTX3GXZ5mIvsUFp/seHgeouKTMFrny34evXeF3hJbic"
                        + "wko+cXRPSxO54W9jHj4WEfqUjKQzothXM=\",\"cVc4RgWDhBfIx4gqbYtG+/ZCPEu34cQpc"
                        + "wFnGmXg2Q5ybTWRnRx1P6/IUIE+37ukGN5QSfRuUkntfFJXfK1pJ8ke//4s0PTgTX3GXZ5"
                        + "mIvsUFp/seHgeouKTMFrny34evXeF3hJbicwko+cXRPSxO54W9jHj4WEfqUjKQzothXM=\"" + ",true,false]",
                """
                        import crypto from "crypto";
                        const EC = `-----BEGIN EC PRIVATE KEY-----
                        MHcCAQEEINjjVplF7oLeYlXJjbV06S5HSDqMlsmeDbi48azBqGiZoAoGCCqGSM49
                        AwEHoUQDQgAE39x99lAXFLGi+AzB+8EPEEphDUJ/4UyQCiiTRce+bDDd7usiY6M8
                        29jMu5mA+jB/AO2d+QemdwtoWMRHAPPmbw==
                        -----END EC PRIVATE KEY-----`;
                        const RSA = `-----BEGIN RSA PRIVATE KEY-----
                        MIICXAIBAAKBgQDXQDFsCaL0dF4MeET0d/bTbstVmg8NLgaw+rKmd/oLibiK83cV
                        kxesnMvOyH2v407olQD65yB9kvlGbCUU8ypYt5CvemMdHgwpOAvN9tOSkHBXsdTD
                        jAnr25rBBinXMtJLt6EY8dpyKBwEDy2nOCg7bHjRDns833GupTz5T9oxAQIDAQAB
                        AoGASvuzu70HpTy8Xn+vFbKMq07XSnSmdaLo9dH/VfpJgqdxQAZcH4nkH19nqBsz
                        nYgDvwXZF45YRSZj6+JUcJ3cy/MU+Dn3uhTiEsS12dXr/i4L2rAdtGUvMlgiiLps
                        h5qoWyR5qIg5ITYj/neU7aZb4ANhazthIuv/aqDpDk57xDkCQQD6KiGbZkz3cWUu
                        L4q39YgnJXiAqV2OeQ85Iq9n6VcV63sAilJaPtpFVd1Z6Bm/8HUrgYh2skokC3C/
                        1734DkDXAkEA3EWShnhcYLATMhv4ekzCgtYFVxDt4ssE9xjnJ2Bvhru8aOaXkJ1N
                        114m7+bUxZhW3nl8WDlHoGTYJI1oHJbp5wJBAJsaLhYEWmn8Y2g8T7x4vf7Pa6QR
                        3hCsnDSnfatmb/kGNBAEssSDPZ9JemD416Y6dtsPh8VYC0HH2hMHtx+p7qcCQCrC
                        TqlP4A7c3z0Q9PE4yWGAjlTScnteEb6t1OFt9PhgpThv2ug1wRCXtFNJqfAZnHNf
                        feXaaK8YJGUkFhvGp+0CQAxUoLbQCLA9YoS96FrXZoY/R4xQKi0R2MDXFP5KeNS0
                        YWe01F5dKcyuuvJwabqLRKJiqlt6oEshEWLjDVn+oz4=
                        -----END RSA PRIVATE KEY-----`;
                        const signer = crypto.createSign("RSA-SHA256");
                        signer.update("ab");
                        signer.update(Buffer.from("c"));
                        const streamed = signer.sign(RSA, "base64");
                        const verifier = crypto.createVerify("sha256").update("abc");
                        return JSON.stringify([crypto.sign("sha256", Buffer.from("abc"), RSA).toString("base64"), streamed,
                            verifier.verify(crypto.createPublicKey(RSA), streamed, "base64"),
                            crypto.verify("sha256", Buffer.from("abd"), RSA, Buffer.from(streamed, "base64"))]);
                        """);
    }

    @Test
    public void test_randomized_signatures_verify_in_every_encoding() {
        assertRun("[true,64,true,true,true,true,false,false]", """
                import crypto from "crypto";
                const EC = `-----BEGIN EC PRIVATE KEY-----
                MHcCAQEEINjjVplF7oLeYlXJjbV06S5HSDqMlsmeDbi48azBqGiZoAoGCCqGSM49
                AwEHoUQDQgAE39x99lAXFLGi+AzB+8EPEEphDUJ/4UyQCiiTRce+bDDd7usiY6M8
                29jMu5mA+jB/AO2d+QemdwtoWMRHAPPmbw==
                -----END EC PRIVATE KEY-----`;
                const RSA = `-----BEGIN RSA PRIVATE KEY-----
                MIICXAIBAAKBgQDXQDFsCaL0dF4MeET0d/bTbstVmg8NLgaw+rKmd/oLibiK83cV
                kxesnMvOyH2v407olQD65yB9kvlGbCUU8ypYt5CvemMdHgwpOAvN9tOSkHBXsdTD
                jAnr25rBBinXMtJLt6EY8dpyKBwEDy2nOCg7bHjRDns833GupTz5T9oxAQIDAQAB
                AoGASvuzu70HpTy8Xn+vFbKMq07XSnSmdaLo9dH/VfpJgqdxQAZcH4nkH19nqBsz
                nYgDvwXZF45YRSZj6+JUcJ3cy/MU+Dn3uhTiEsS12dXr/i4L2rAdtGUvMlgiiLps
                h5qoWyR5qIg5ITYj/neU7aZb4ANhazthIuv/aqDpDk57xDkCQQD6KiGbZkz3cWUu
                L4q39YgnJXiAqV2OeQ85Iq9n6VcV63sAilJaPtpFVd1Z6Bm/8HUrgYh2skokC3C/
                1734DkDXAkEA3EWShnhcYLATMhv4ekzCgtYFVxDt4ssE9xjnJ2Bvhru8aOaXkJ1N
                114m7+bUxZhW3nl8WDlHoGTYJI1oHJbp5wJBAJsaLhYEWmn8Y2g8T7x4vf7Pa6QR
                3hCsnDSnfatmb/kGNBAEssSDPZ9JemD416Y6dtsPh8VYC0HH2hMHtx+p7qcCQCrC
                TqlP4A7c3z0Q9PE4yWGAjlTScnteEb6t1OFt9PhgpThv2ug1wRCXtFNJqfAZnHNf
                feXaaK8YJGUkFhvGp+0CQAxUoLbQCLA9YoS96FrXZoY/R4xQKi0R2MDXFP5KeNS0
                YWe01F5dKcyuuvJwabqLRKJiqlt6oEshEWLjDVn+oz4=
                -----END RSA PRIVATE KEY-----`;
                const data = Buffer.from("message");
                const der = crypto.sign("sha256", data, EC);
                const p1363 = crypto.sign("sha384", data, { key: EC, dsaEncoding: "ieee-p1363" });
                const pss = crypto.sign("sha256", data, { key: RSA, padding: crypto.constants.RSA_PKCS1_PSS_PADDING });
                const pssDigestSalt = crypto.sign("sha256", data, { key: RSA, padding: 6, saltLength: 32 });
                return JSON.stringify([crypto.verify("sha256", data, EC, der), p1363.length,
                    crypto.verify("sha384", data, { key: EC, dsaEncoding: "ieee-p1363" }, p1363),
                    crypto.verify("sha256", data, { key: RSA, padding: 6 }, pss),
                    crypto.verify("sha256", data, { key: RSA, padding: 6 }, pssDigestSalt),
                    crypto.verify("sha256", data, { key: RSA, padding: 6, saltLength: 32 }, pssDigestSalt),
                    crypto.verify("sha256", Buffer.from("other"), { key: RSA, padding: 6 }, pss),
                    crypto.verify("sha256", data, EC, Buffer.alloc(8))]);
                """);
    }

    @Test
    public void test_generated_key_pairs_sign_and_agree() {
        assertRun("[64,true,\"ed25519\",true,48,true,true]",
                """
                        import crypto from "crypto";
                        const ed = crypto.generateKeyPairSync("ed25519");
                        const signature = crypto.sign(null, Buffer.from("m"), ed.privateKey);
                        const alice = crypto.generateKeyPairSync("x25519");
                        const bob = crypto.generateKeyPairSync("x25519");
                        const ecA = crypto.generateKeyPairSync("ec", { namedCurve: "P-384" });
                        const ecB = crypto.generateKeyPairSync("ec", { namedCurve: "secp384r1" });
                        const encoded = crypto.generateKeyPairSync("rsa", { modulusLength: 1024, publicKeyEncoding: { type: "spki",
                            format: "pem" }, privateKeyEncoding: { type: "pkcs8", format: "pem" } });
                        return JSON.stringify([signature.length, crypto.verify(null, Buffer.from("m"), ed.publicKey, signature),
                            ed.publicKey.asymmetricKeyType, crypto.diffieHellman({ privateKey: alice.privateKey, publicKey: bob.publicKey })
                                .equals(crypto.diffieHellman({ privateKey: bob.privateKey, publicKey: alice.publicKey })),
                            crypto.diffieHellman({ privateKey: ecA.privateKey, publicKey: ecB.publicKey }).length,
                            encoded.publicKey.startsWith("-----BEGIN PUBLIC KEY-----"), encoded.privateKey.startsWith("-----BEGIN PRIVATE KEY")]);
                        """);
    }

    @Test
    public void test_generate_key_pair_calls_back_with_both_keys() {
        assertRun("[[null,\"public\",\"private\",\"prime256v1\"],[null,8],32]", """
                import crypto from "crypto";
                const pair = await new Promise((resolve) => crypto.generateKeyPair("ec", { namedCurve: "prime256v1" },
                    (error, publicKey, privateKey) => resolve([error, publicKey.type, privateKey.type,
                        publicKey.asymmetricKeyDetails.namedCurve])));
                const secret = await new Promise((resolve) => crypto.generateKey("hmac", { length: 64 }, (error, key) =>
                    resolve([error, key.symmetricKeySize])));
                return JSON.stringify([pair, secret, crypto.generateKeySync("aes", { length: 256 }).symmetricKeySize]);
                """);
    }

    @Test
    public void test_rsa_encryption_round_trips_with_oaep_and_pkcs1() {
        assertRun("[128,\"top\",\"label\",\"Error\",128]",
                """
                        import crypto from "crypto";
                        const EC = `-----BEGIN EC PRIVATE KEY-----
                        MHcCAQEEINjjVplF7oLeYlXJjbV06S5HSDqMlsmeDbi48azBqGiZoAoGCCqGSM49
                        AwEHoUQDQgAE39x99lAXFLGi+AzB+8EPEEphDUJ/4UyQCiiTRce+bDDd7usiY6M8
                        29jMu5mA+jB/AO2d+QemdwtoWMRHAPPmbw==
                        -----END EC PRIVATE KEY-----`;
                        const RSA = `-----BEGIN RSA PRIVATE KEY-----
                        MIICXAIBAAKBgQDXQDFsCaL0dF4MeET0d/bTbstVmg8NLgaw+rKmd/oLibiK83cV
                        kxesnMvOyH2v407olQD65yB9kvlGbCUU8ypYt5CvemMdHgwpOAvN9tOSkHBXsdTD
                        jAnr25rBBinXMtJLt6EY8dpyKBwEDy2nOCg7bHjRDns833GupTz5T9oxAQIDAQAB
                        AoGASvuzu70HpTy8Xn+vFbKMq07XSnSmdaLo9dH/VfpJgqdxQAZcH4nkH19nqBsz
                        nYgDvwXZF45YRSZj6+JUcJ3cy/MU+Dn3uhTiEsS12dXr/i4L2rAdtGUvMlgiiLps
                        h5qoWyR5qIg5ITYj/neU7aZb4ANhazthIuv/aqDpDk57xDkCQQD6KiGbZkz3cWUu
                        L4q39YgnJXiAqV2OeQ85Iq9n6VcV63sAilJaPtpFVd1Z6Bm/8HUrgYh2skokC3C/
                        1734DkDXAkEA3EWShnhcYLATMhv4ekzCgtYFVxDt4ssE9xjnJ2Bvhru8aOaXkJ1N
                        114m7+bUxZhW3nl8WDlHoGTYJI1oHJbp5wJBAJsaLhYEWmn8Y2g8T7x4vf7Pa6QR
                        3hCsnDSnfatmb/kGNBAEssSDPZ9JemD416Y6dtsPh8VYC0HH2hMHtx+p7qcCQCrC
                        TqlP4A7c3z0Q9PE4yWGAjlTScnteEb6t1OFt9PhgpThv2ug1wRCXtFNJqfAZnHNf
                        feXaaK8YJGUkFhvGp+0CQAxUoLbQCLA9YoS96FrXZoY/R4xQKi0R2MDXFP5KeNS0
                        YWe01F5dKcyuuvJwabqLRKJiqlt6oEshEWLjDVn+oz4=
                        -----END RSA PRIVATE KEY-----`;
                        const oaep = crypto.publicEncrypt(RSA, Buffer.from("top"));
                        const sha256 = crypto.publicEncrypt({ key: crypto.createPublicKey(RSA), oaepHash: "sha256", oaepLabel: Buffer.from("l") },
                            Buffer.from("label"));
                        let tampered;
                        try { crypto.privateDecrypt({ key: RSA, oaepHash: "sha256" }, sha256); } catch (error) { tampered = error.name; }
                        return JSON.stringify([oaep.length, crypto.privateDecrypt(RSA, oaep).toString(),
                            crypto.privateDecrypt({ key: RSA, oaepHash: "sha256", oaepLabel: Buffer.from("l") }, sha256).toString(), tampered,
                            crypto.publicEncrypt({ key: RSA, padding: crypto.constants.RSA_PKCS1_PADDING }, Buffer.from("x")).length]);
                        """);
    }

    @Test
    public void test_secret_keys_and_web_crypto_keys_convert() {
        assertRun(
                "[\"secret\",3,\"abc\",{\"kty\":\"oct\",\"k\":\"YWJj\"},true,3,\"ed25519\",\"public\",\""
                        + "TypeError\"]",
                """
                        import crypto, { KeyObject } from "crypto";
                        const secret = crypto.createSecretKey("abc", "utf8");
                        const hmacKey = await globalThis.crypto.subtle.importKey("raw", new Uint8Array([1, 2, 3]),
                            { name: "HMAC", hash: "SHA-256" }, true, ["sign"]);
                        const pair = await globalThis.crypto.subtle.generateKey("Ed25519", true, ["sign", "verify"]);
                        const converted = KeyObject.from(hmacKey);
                        let illegal;
                        try { new KeyObject(); } catch (error) { illegal = error.name; }
                        return JSON.stringify([secret.type, secret.symmetricKeySize, secret.export().toString(), secret.export({ format: "jwk" }),
                            secret.equals(crypto.createSecretKey(Buffer.from("abc"))), converted.symmetricKeySize,
                            KeyObject.from(pair.privateKey).asymmetricKeyType, KeyObject.from(pair.publicKey).type, illegal]);
                        """);
    }

    @Test
    public void test_key_misuse_is_rejected() {
        assertRun(
                "[\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_VALUE\",\"T"
                        + "ypeError:ERR_INVALID_ARG_TYPE\",\"TypeError:ERR_INVALID_ARG_TYPE\",\"TypeE"
                        + "rror:ERR_INVALID_ARG_VALUE\",\"TypeError:ERR_INVALID_ARG_VALUE\",\"TypeErr"
                        + "or:ERR_INVALID_ARG_VALUE\"]",
                """
                        import crypto from "crypto";
                        const EC = `-----BEGIN EC PRIVATE KEY-----
                        MHcCAQEEINjjVplF7oLeYlXJjbV06S5HSDqMlsmeDbi48azBqGiZoAoGCCqGSM49
                        AwEHoUQDQgAE39x99lAXFLGi+AzB+8EPEEphDUJ/4UyQCiiTRce+bDDd7usiY6M8
                        29jMu5mA+jB/AO2d+QemdwtoWMRHAPPmbw==
                        -----END EC PRIVATE KEY-----`;
                        const RSA = `-----BEGIN RSA PRIVATE KEY-----
                        MIICXAIBAAKBgQDXQDFsCaL0dF4MeET0d/bTbstVmg8NLgaw+rKmd/oLibiK83cV
                        kxesnMvOyH2v407olQD65yB9kvlGbCUU8ypYt5CvemMdHgwpOAvN9tOSkHBXsdTD
                        jAnr25rBBinXMtJLt6EY8dpyKBwEDy2nOCg7bHjRDns833GupTz5T9oxAQIDAQAB
                        AoGASvuzu70HpTy8Xn+vFbKMq07XSnSmdaLo9dH/VfpJgqdxQAZcH4nkH19nqBsz
                        nYgDvwXZF45YRSZj6+JUcJ3cy/MU+Dn3uhTiEsS12dXr/i4L2rAdtGUvMlgiiLps
                        h5qoWyR5qIg5ITYj/neU7aZb4ANhazthIuv/aqDpDk57xDkCQQD6KiGbZkz3cWUu
                        L4q39YgnJXiAqV2OeQ85Iq9n6VcV63sAilJaPtpFVd1Z6Bm/8HUrgYh2skokC3C/
                        1734DkDXAkEA3EWShnhcYLATMhv4ekzCgtYFVxDt4ssE9xjnJ2Bvhru8aOaXkJ1N
                        114m7+bUxZhW3nl8WDlHoGTYJI1oHJbp5wJBAJsaLhYEWmn8Y2g8T7x4vf7Pa6QR
                        3hCsnDSnfatmb/kGNBAEssSDPZ9JemD416Y6dtsPh8VYC0HH2hMHtx+p7qcCQCrC
                        TqlP4A7c3z0Q9PE4yWGAjlTScnteEb6t1OFt9PhgpThv2ug1wRCXtFNJqfAZnHNf
                        feXaaK8YJGUkFhvGp+0CQAxUoLbQCLA9YoS96FrXZoY/R4xQKi0R2MDXFP5KeNS0
                        YWe01F5dKcyuuvJwabqLRKJiqlt6oEshEWLjDVn+oz4=
                        -----END RSA PRIVATE KEY-----`;
                        const failures = [];
                        for (const attempt of [() => crypto.createPrivateKey(crypto.createPublicKey(RSA)),
                            () => crypto.createSecretKey(Buffer.from("k")).export({ format: "pem" }),
                            () => crypto.createPublicKey(RSA).equals("x"), () => crypto.createPublicKey(42),
                            () => crypto.generateKeySync("aes", { length: 100 }), () => crypto.createPublicKey(RSA).export({ format: "pem",
                                type: "pkcs8" }), () => crypto.createPrivateKey({ key: RSA, format: "xml" })]) {
                            try { attempt(); failures.push("none"); } catch (error) { failures.push(`${error.name}:${error.code}`); }
                        }
                        return JSON.stringify(failures);
                        """);
    }
}
