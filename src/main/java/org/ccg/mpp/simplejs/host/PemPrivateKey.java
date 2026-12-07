package org.ccg.mpp.simplejs.host;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.List;

public final class PemPrivateKey {
    static final List<String> ALGORITHMS = List.of("RSA", "EC", "EdDSA", "RSASSA-PSS");
    static final byte[] RSA_ALGORITHM = {0x30, 0x0D, 0x06, 0x09, 0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7,
            0x0D, 0x01, 0x01, 0x01, 0x05, 0x00};
    private static final byte[] EC_PUBLIC_KEY_OID = {0x06, 0x07, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x02,
            0x01};
    private static final byte[] VERSION_ZERO = {0x02, 0x01, 0x00};
    private static final int TAG_EC_PARAMETERS = 0xA0;

    private PemPrivateKey() {
    }

    public static PrivateKey parse(String pem) throws GeneralSecurityException {
        for (final var block : Pem.blocks(pem)) {
            switch (block.label()) {
                case "PRIVATE KEY" -> {
                    return keyOf(block.decode());
                }
                case "RSA PRIVATE KEY" -> {
                    return keyOf(pkcs8(RSA_ALGORITHM, block.decode()));
                }
                case "EC PRIVATE KEY" -> {
                    final var sec1 = block.decode();
                    return keyOf(pkcs8(Der.sequence(EC_PUBLIC_KEY_OID, curveOf(sec1)), sec1));
                }
                default -> {
                }
            }
        }
        throw new GeneralSecurityException("no unencrypted PKCS#8, RSA or EC private key in the key option");
    }

    private static PrivateKey keyOf(byte[] pkcs8) throws GeneralSecurityException {
        GeneralSecurityException last = null;
        for (final var algorithm : ALGORITHMS) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            } catch (GeneralSecurityException refused) {
                last = refused;
            }
        }
        throw new GeneralSecurityException("the private key could not be read", last);
    }

    private static byte[] pkcs8(byte[] algorithm, byte[] key) {
        return Der.sequence(VERSION_ZERO, algorithm, Der.tlv(Der.TAG_OCTET_STRING, key));
    }

    private static byte[] curveOf(byte[] sec1) throws GeneralSecurityException {
        final var outer = new Der.Reader(sec1).next();
        if (outer.tag() != Der.TAG_SEQUENCE) {
            throw new GeneralSecurityException("the EC private key is not a DER sequence");
        }
        final var fields = new Der.Reader(Arrays.copyOfRange(sec1, outer.start(), outer.end()));
        while (fields.hasNext()) {
            final var field = fields.next();
            if (field.tag() == TAG_EC_PARAMETERS) {
                return Arrays.copyOfRange(fields.bytes(), field.start(), field.end());
            }
        }
        throw new GeneralSecurityException("the EC private key does not name its curve");
    }
}
