package org.ccg.mpp.simplejs.builtins.subtle;

final class JwkAlgs {
    private JwkAlgs() {
    }

    static String bits(String hash) {
        return hash.substring(hash.indexOf('-') + 1);
    }

    static String rsa(String name, String hash) {
        final var bits = bits(hash);
        return switch (name) {
            case AlgorithmParams.RSASSA -> "RS" + bits;
            case AlgorithmParams.RSA_PSS -> "PS" + bits;
            default -> "1".equals(bits) ? "RSA-OAEP" : "RSA-OAEP-" + bits;
        };
    }

    static String hmac(String hash) {
        return "HS" + bits(hash);
    }

    static String aes(String name, int lengthBits) {
        return "A" + lengthBits + name.substring(name.indexOf('-') + 1);
    }

    static String okp(String name, String requested) {
        return name.equals(requested) || "EdDSA".equals(requested) ? requested : name;
    }

    static String forExport(KeyAlgorithm algorithm) {
        final var name = algorithm.name();
        if (AlgorithmParams.RSA.contains(name)) {
            return rsa(name, algorithm.hash());
        }
        if (AlgorithmParams.HMAC.equals(name)) {
            return hmac(algorithm.hash());
        }
        if (AlgorithmParams.AES.contains(name)) {
            return aes(name, algorithm.length());
        }
        return AlgorithmParams.ED25519.equals(name) ? name : null;
    }
}
