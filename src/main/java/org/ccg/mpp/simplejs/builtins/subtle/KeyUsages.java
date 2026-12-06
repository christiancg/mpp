package org.ccg.mpp.simplejs.builtins.subtle;

import java.util.ArrayList;
import java.util.List;

final class KeyUsages {
    static final List<String> ALL = List.of("encrypt", "decrypt", "sign", "verify", "deriveKey", "deriveBits",
            "wrapKey", "unwrapKey");
    private static final List<String> SIGNING_PUBLIC = List.of("verify");
    private static final List<String> SIGNING_PRIVATE = List.of("sign");
    private static final List<String> DERIVING = List.of("deriveKey", "deriveBits");

    private KeyUsages() {
    }

    static List<String> publicUsages(String algorithm) {
        return switch (algorithm) {
            case AlgorithmParams.RSA_OAEP -> List.of("encrypt", "wrapKey");
            case AlgorithmParams.ECDH, AlgorithmParams.X25519 -> List.of();
            default -> SIGNING_PUBLIC;
        };
    }

    static List<String> privateUsages(String algorithm) {
        return switch (algorithm) {
            case AlgorithmParams.RSA_OAEP -> List.of("decrypt", "unwrapKey");
            case AlgorithmParams.ECDH, AlgorithmParams.X25519 -> DERIVING;
            default -> SIGNING_PRIVATE;
        };
    }

    static List<String> secretUsages(String algorithm) {
        return switch (algorithm) {
            case AlgorithmParams.AES_KW -> List.of("wrapKey", "unwrapKey");
            case AlgorithmParams.HMAC -> List.of("sign", "verify");
            case AlgorithmParams.HKDF, AlgorithmParams.PBKDF2 -> DERIVING;
            default -> List.of("encrypt", "decrypt", "wrapKey", "unwrapKey");
        };
    }

    static List<String> allowed(String algorithm, String type) {
        return switch (type) {
            case "public" -> publicUsages(algorithm);
            case "private" -> privateUsages(algorithm);
            default -> secretUsages(algorithm);
        };
    }

    static void requireAllowed(List<String> usages, List<String> allowed, String algorithm) {
        for (final var usage : usages) {
            if (!allowed.contains(usage)) {
                throw WebCryptoException.syntax("'" + usage + "' is not a valid usage for this " + algorithm + " key");
            }
        }
    }

    static List<String> within(List<String> usages, List<String> allowed) {
        final var kept = new ArrayList<String>();
        for (final var usage : ALL) {
            if (usages.contains(usage) && allowed.contains(usage)) {
                kept.add(usage);
            }
        }
        return kept;
    }

    static void requireNonEmpty(List<String> usages, String type) {
        if (usages.isEmpty() && !"public".equals(type)) {
            throw WebCryptoException.syntax("A " + type + " key needs at least one usage");
        }
    }
}
