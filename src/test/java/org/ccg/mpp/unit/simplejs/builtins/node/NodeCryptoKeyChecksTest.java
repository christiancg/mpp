package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeCryptoKeyChecksTest {
    @Test
    public void test_an_ec_public_key_off_its_curve_is_refused_on_import() {
        assertRun("[true,\"TypeError\",\"TypeError\"]", """
                import { createPublicKey, generateKeyPairSync } from "crypto";
                const { publicKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
                const der = publicKey.export({ type: "spki", format: "der" });
                const valid = createPublicKey({ key: der, format: "der", type: "spki" }).equals(publicKey);
                const tampered = Buffer.from(der);
                tampered[tampered.length - 1] ^= 1;
                const failures = [];
                const pem = ["-----BEGIN PUBLIC KEY-----", tampered.toString("base64"), "-----END PUBLIC KEY-----"]
                    .join("\\n");
                for (const attempt of [() => createPublicKey({ key: tampered, format: "der", type: "spki" }),
                    () => createPublicKey(pem)]) {
                    try { attempt(); failures.push("none"); } catch (error) { failures.push(error.name); }
                }
                return JSON.stringify([valid, ...failures]);
                """);
    }

    @Test
    public void test_an_x25519_agreement_with_a_low_order_point_is_refused() {
        assertRun("\"Error\"", """
                import { createPublicKey, diffieHellman, generateKeyPairSync } from "crypto";
                const zeroPoint = Buffer.concat([Buffer.from("302a300506032b656e032100", "hex"), Buffer.alloc(32)]);
                const publicKey = createPublicKey({ key: zeroPoint, format: "der", type: "spki" });
                try {
                    diffieHellman({ privateKey: generateKeyPairSync("x25519").privateKey, publicKey });
                    return JSON.stringify("none");
                } catch (error) {
                    return JSON.stringify(error.name);
                }
                """);
    }
}
