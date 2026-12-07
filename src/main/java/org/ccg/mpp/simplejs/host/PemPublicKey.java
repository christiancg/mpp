package org.ccg.mpp.simplejs.host;

import java.io.ByteArrayInputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.spec.X509EncodedKeySpec;

public final class PemPublicKey {
    private PemPublicKey() {
    }

    public static PublicKey parse(String pem) throws GeneralSecurityException {
        for (final var block : Pem.blocks(pem)) {
            switch (block.label()) {
                case "PUBLIC KEY" -> {
                    return keyOf(block.decode());
                }
                case "RSA PUBLIC KEY" -> {
                    return keyOf(Der.sequence(PemPrivateKey.RSA_ALGORITHM, bitString(block.decode())));
                }
                case "CERTIFICATE" -> {
                    return CertificateFactory.getInstance("X.509")
                            .generateCertificate(new ByteArrayInputStream(block.decode())).getPublicKey();
                }
                default -> {
                }
            }
        }
        throw new GeneralSecurityException("no PUBLIC KEY, RSA PUBLIC KEY or CERTIFICATE block in the key");
    }

    private static PublicKey keyOf(byte[] spki) throws GeneralSecurityException {
        GeneralSecurityException last = null;
        for (final var algorithm : PemPrivateKey.ALGORITHMS) {
            try {
                return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(spki));
            } catch (GeneralSecurityException refused) {
                last = refused;
            }
        }
        throw new GeneralSecurityException("the public key could not be read", last);
    }

    private static byte[] bitString(byte[] content) {
        final var withUnusedBits = new byte[content.length + 1];
        System.arraycopy(content, 0, withUnusedBits, 1, content.length);
        return Der.tlv(Der.TAG_BIT_STRING, withUnusedBits);
    }
}
