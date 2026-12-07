package org.ccg.mpp.simplejs.builtins.node;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;

final class NodeDigests {
    static final List<String> NAMES = List.of("md5", "sha1", "sha224", "sha256", "sha384", "sha512", "sha512-224",
            "sha512-256", "sha3-224", "sha3-256", "sha3-384", "sha3-512");
    private static final String RSA_PREFIX = "rsa-";
    private static final String SHA = "sha";
    private static final String SHA3 = "sha3-";

    private NodeDigests() {
    }

    static String jdkName(String requested) {
        var name = requested.toLowerCase(Locale.ROOT);
        if (name.startsWith(RSA_PREFIX)) {
            name = name.substring(RSA_PREFIX.length());
        }
        if (name.startsWith("sha-")) {
            name = SHA + name.substring(SHA.length() + 1);
        }
        if (!NAMES.contains(name)) {
            return null;
        }
        if ("md5".equals(name)) {
            return "MD5";
        }
        if (name.startsWith(SHA3)) {
            return "SHA3-" + name.substring(SHA3.length());
        }
        if (name.startsWith("sha512-")) {
            return "SHA-512/" + name.substring("sha512-".length());
        }
        return "SHA-" + name.substring(SHA.length());
    }

    static MessageDigest digest(String requested, Intrinsics intrinsics) {
        final var name = jdkName(requested);
        try {
            if (name != null) {
                return MessageDigest.getInstance(name);
            }
        } catch (GeneralSecurityException unavailable) {
            throw unsupported(intrinsics);
        }
        throw unsupported(intrinsics);
    }

    static String macName(String requested, Intrinsics intrinsics) {
        final var name = jdkName(requested);
        if (name == null) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_DIGEST",
                    "Invalid digest: " + requested);
        }
        return "Hmac" + (name.startsWith("SHA-") ? SHA.toUpperCase(Locale.ROOT) + name.substring(4) : name);
    }

    static Mac mac(String requested, byte[] key, Intrinsics intrinsics) {
        final var name = macName(requested, intrinsics);
        try {
            final var mac = Mac.getInstance(name);
            mac.init(new SecretKeySpec(key.length == 0 ? new byte[1] : key, name));
            return mac;
        } catch (GeneralSecurityException unavailable) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_DIGEST",
                    "Invalid digest: " + requested);
        }
    }

    static String signatureName(String requested, String keyAlgorithm, Intrinsics intrinsics) {
        final var name = jdkName(requested);
        if (name == null) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_DIGEST",
                    "Invalid digest: " + requested);
        }
        return (name.startsWith("SHA-") ? "SHA" + name.substring(4) : name) + "with" + keyAlgorithm;
    }

    private static RuntimeException unsupported(Intrinsics intrinsics) {
        return new JsThrowException(intrinsics.makeError("Error", "Digest method not supported"));
    }
}
