package org.ccg.mpp.simplejs.host;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;

public final class KeyPairMatch {
    private static final byte[] PROBE = "mpp client certificate key check".getBytes(StandardCharsets.US_ASCII);
    private static final int PSS_SALT_BYTES = 32;

    private KeyPairMatch() {
    }

    public static boolean matches(PrivateKey key, PublicKey certified) throws GeneralSecurityException {
        if (!key.getAlgorithm().equals(certified.getAlgorithm())) {
            return false;
        }
        final var signature = signatureFor(key);
        signature.initSign(key);
        signature.update(PROBE);
        final var signed = signature.sign();
        signature.initVerify(certified);
        signature.update(PROBE);
        return signature.verify(signed);
    }

    private static Signature signatureFor(PrivateKey key) throws GeneralSecurityException {
        return switch (key.getAlgorithm()) {
            case "RSA" -> Signature.getInstance("SHA256withRSA");
            case "EC" -> Signature.getInstance("SHA256withECDSA");
            case "RSASSA-PSS" -> {
                final var pss = Signature.getInstance("RSASSA-PSS");
                final var own = key instanceof RSAKey rsa ? rsa.getParams() : null;
                pss.setParameter(own != null
                        ? own
                        : new PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSS_SALT_BYTES,
                                PSSParameterSpec.TRAILER_FIELD_BC));
                yield pss;
            }
            default -> Signature.getInstance(key.getAlgorithm());
        };
    }
}
