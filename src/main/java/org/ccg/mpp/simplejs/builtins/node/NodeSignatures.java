package org.ccg.mpp.simplejs.builtins.node;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.node.NodeKeyReader.NodeKey;
import org.ccg.mpp.simplejs.builtins.subtle.KeyMaterial;

final class NodeSignatures {
    static final int PKCS1_PADDING = 1;
    static final int OAEP_PADDING = 4;
    static final int PSS_PADDING = 6;
    static final int SALT_DIGEST = -1;
    static final int SALT_MAX = -2;
    private static final String DEFAULT_DIGEST = "sha256";
    private static final int TRAILER_FIELD = 1;
    private static final long KEY_OPERATION_WORK = 1L << 16;

    record Options(String digest, String dsaEncoding, int padding, int saltLength) {
    }

    private NodeSignatures() {
    }

    static byte[] sign(NodeKey key, byte[] data, Options options, InterpreterOps ops, Intrinsics intrinsics) {
        if (!NodeKeyReader.PRIVATE.equals(key.type())) {
            throw NodeKeyReader.invalid(intrinsics, "Signing requires a private key");
        }
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        try {
            final var signature = signature(key, options, options.saltLength(), intrinsics);
            signature.initSign((PrivateKey) key.key());
            signature.update(data);
            return signature.sign();
        } catch (GeneralSecurityException refused) {
            throw failed(intrinsics, "Signing failed: " + refused.getMessage());
        }
    }

    static boolean verify(NodeKey key, byte[] data, byte[] signed, Options options, InterpreterOps ops,
            Intrinsics intrinsics) {
        final var publicKey = NodeKeyReader.derived(key, intrinsics);
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        var salt = options.saltLength();
        if (salt == SALT_MAX && isPss(publicKey, options) && publicKey.key() instanceof RSAPublicKey rsa) {
            final var hash = NodeDigests.jdkName(options.digest() == null ? DEFAULT_DIGEST : options.digest());
            salt = hash == null ? NodePss.UNKNOWN : NodePss.saltLength(rsa, signed, hash);
            if (salt == NodePss.UNKNOWN) {
                return false;
            }
        }
        return verifies(publicKey, data, signed, options, salt, intrinsics);
    }

    private static boolean verifies(NodeKey publicKey, byte[] data, byte[] signed, Options options, int salt,
            Intrinsics intrinsics) {
        try {
            final var signature = signature(publicKey, options, salt, intrinsics);
            signature.initVerify((PublicKey) publicKey.key());
            signature.update(data);
            return signature.verify(signed);
        } catch (GeneralSecurityException | IllegalArgumentException malformed) {
            return false;
        }
    }

    static byte[] rsaCrypt(boolean encrypt, NodeKey key, byte[] data, int padding, String oaepHash, byte[] label,
            InterpreterOps ops, Intrinsics intrinsics) {
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        if (!"RSA".equals(key.key().getAlgorithm())) {
            throw NodeKeyReader.invalid(intrinsics, "RSA encryption requires an RSA key");
        }
        final var target = encrypt ? NodeKeyReader.derived(key, intrinsics) : key;
        if (!encrypt && !NodeKeyReader.PRIVATE.equals(key.type())) {
            throw NodeKeyReader.invalid(intrinsics, "Decryption requires a private key");
        }
        try {
            final Cipher cipher;
            if (padding == OAEP_PADDING) {
                final var hash = NodeDigests.jdkName(oaepHash);
                if (hash == null) {
                    throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_OSSL_EVP_INVALID_DIGEST",
                            "Invalid digest: " + oaepHash);
                }
                cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
                cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, target.key(), new OAEPParameterSpec(
                        hash, "MGF1", new MGF1ParameterSpec(hash), new PSource.PSpecified(label)));
            } else if (padding == PKCS1_PADDING && encrypt) {
                cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
                cipher.init(Cipher.ENCRYPT_MODE, target.key());
            } else {
                throw NodeErrors.withCode(intrinsics, "Error", "ERR_OSSL_RSA_UNKNOWN_PADDING_TYPE",
                        "Only RSA_PKCS1_OAEP_PADDING is supported, and RSA_PKCS1_PADDING for publicEncrypt");
            }
            return cipher.doFinal(data);
        } catch (GeneralSecurityException refused) {
            throw failed(intrinsics, (encrypt ? "Encryption" : "Decryption") + " failed: " + refused.getMessage());
        }
    }

    static byte[] agree(NodeKey privateKey, NodeKey publicKey, InterpreterOps ops, Intrinsics intrinsics) {
        InterpreterOps.paceWork(ops, KEY_OPERATION_WORK);
        if (!NodeKeyReader.PRIVATE.equals(privateKey.type()) || !NodeKeyReader.PUBLIC.equals(publicKey.type())) {
            throw NodeKeyReader.invalid(intrinsics, "diffieHellman needs a private and a public key");
        }
        try {
            final var agreement = KeyAgreement
                    .getInstance("EC".equals(privateKey.key().getAlgorithm()) ? "ECDH" : "XDH");
            agreement.init(privateKey.key());
            agreement.doPhase(publicKey.key(), true);
            final var secret = agreement.generateSecret();
            if (isAllZero(secret)) {
                throw failed(intrinsics, "Key agreement produced an all-zero secret");
            }
            return secret;
        } catch (GeneralSecurityException refused) {
            throw failed(intrinsics, "Key agreement failed: " + refused.getMessage());
        }
    }

    private static Signature signature(NodeKey key, Options options, int saltLength, Intrinsics intrinsics)
            throws GeneralSecurityException {
        final var algorithm = key.key().getAlgorithm();
        final var digest = options.digest() == null ? DEFAULT_DIGEST : options.digest();
        return switch (algorithm) {
            case "RSA",
                    "RSASSA-PSS" ->
                isPss(key, options)
                        ? pss(key, digest, saltLength, intrinsics)
                        : Signature.getInstance(NodeDigests.signatureName(digest, "RSA", intrinsics));
            case "EC" -> Signature.getInstance(NodeDigests.signatureName(digest,
                    "ieee-p1363".equals(options.dsaEncoding()) ? "ECDSAinP1363Format" : "ECDSA", intrinsics));
            default -> {
                final var curve = KeyMaterial.okpCurve(key.key());
                if (curve == null || !curve.startsWith("Ed")) {
                    throw NodeKeyReader.invalid(intrinsics, "A " + algorithm + " key cannot sign or verify");
                }
                yield Signature.getInstance(curve);
            }
        };
    }

    private static boolean isAllZero(byte[] bytes) {
        var bits = 0;
        for (final var value : bytes) {
            bits |= value;
        }
        return bits == 0;
    }

    private static boolean isPss(NodeKey key, Options options) {
        return "RSASSA-PSS".equals(key.key().getAlgorithm()) || options.padding() == PSS_PADDING;
    }

    private static Signature pss(NodeKey key, String digest, int saltLength, Intrinsics intrinsics)
            throws GeneralSecurityException {
        final var hash = NodeDigests.jdkName(digest);
        if (hash == null) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_DIGEST",
                    "Invalid digest: " + digest);
        }
        final var hashBytes = MessageDigest.getInstance(hash).getDigestLength();
        final var modulusBits = ((RSAKey) key.key()).getModulus().bitLength();
        final var salt = switch (saltLength) {
            case SALT_DIGEST -> hashBytes;
            case SALT_MAX -> (modulusBits - 1 + 7) / 8 - hashBytes - 2;
            default -> saltLength;
        };
        final var signature = Signature.getInstance("RSASSA-PSS");
        signature.setParameter(new PSSParameterSpec(hash, "MGF1", new MGF1ParameterSpec(hash), salt, TRAILER_FIELD));
        return signature;
    }

    private static RuntimeException failed(Intrinsics intrinsics, String message) {
        return NodeErrors.withCode(intrinsics, "Error", "ERR_CRYPTO_OPERATION_FAILED", message);
    }
}
