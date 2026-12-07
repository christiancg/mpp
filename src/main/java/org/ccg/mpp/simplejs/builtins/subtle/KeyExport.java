package org.ccg.mpp.simplejs.builtins.subtle;

import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.util.Map;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.values.JsValue;

final class KeyExport {
    private KeyExport() {
    }

    static byte[] bytes(String format, CryptoKeyState state) {
        requireExtractable(state);
        final var key = state.getKey();
        return switch (format) {
            case "raw" -> {
                if ("private".equals(state.getType())) {
                    throw WebCryptoException.invalidAccess("A private key cannot be exported as raw");
                }
                if (key instanceof ECPublicKey ec) {
                    yield Curves.encodePoint(ec);
                }
                if (key instanceof PublicKey okp && !AlgorithmParams.RSA.contains(state.getAlgorithm().name())) {
                    yield Curves.encodeOkp(okp);
                }
                if (key instanceof PublicKey) {
                    throw WebCryptoException.notSupported("RSA keys cannot be exported as raw");
                }
                yield key.getEncoded();
            }
            case "spki" -> {
                if (!(key instanceof PublicKey)) {
                    throw WebCryptoException.invalidAccess("Only a public key can be exported as spki");
                }
                yield key.getEncoded();
            }
            case "pkcs8" -> {
                if (!(key instanceof PrivateKey)) {
                    throw WebCryptoException.invalidAccess("Only a private key can be exported as pkcs8");
                }
                yield key.getEncoded();
            }
            default -> throw new TypeErrorException("Unsupported key format: " + format);
        };
    }

    static Map<String, JsValue> jwk(CryptoKeyState state) {
        requireExtractable(state);
        final var name = state.getAlgorithm().name();
        if (AlgorithmParams.HKDF.equals(name) || AlgorithmParams.PBKDF2.equals(name)) {
            throw WebCryptoException.notSupported(name + " keys cannot be exported");
        }
        return Jwk.export(state, JwkAlgs.forExport(state.getAlgorithm()));
    }

    private static void requireExtractable(CryptoKeyState state) {
        if (!state.isExtractable()) {
            throw WebCryptoException.invalidAccess("The key is not extractable");
        }
    }
}
