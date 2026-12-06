package org.ccg.mpp.simplejs.builtins.subtle;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;

final class CryptoOperations {
    static final long MAX_ITERATIONS = 10_000_000L;
    private static final long KEY_OPERATION_WORK = 1L << 16;
    private static final int MAX_HKDF_BLOCKS = 255;

    private CryptoOperations() {
    }

    static byte[] digest(String hash, byte[] data, InterpreterOps ops) {
        InterpreterOps.paceWork(ops, data.length);
        try {
            return MessageDigest.getInstance(hash).digest(data);
        } catch (GeneralSecurityException missing) {
            throw WebCryptoException.notSupported("Unsupported digest " + hash);
        }
    }

    static byte[] sign(AlgorithmParams params, CryptoKeyState key, byte[] data, InterpreterOps ops) {
        key.requireUsage("sign", params.name());
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        try {
            if (AlgorithmParams.HMAC.equals(params.name())) {
                return mac(key).doFinal(data);
            }
            final var signature = signature(params, key);
            signature.initSign((PrivateKey) key.getKey());
            signature.update(data);
            return signature.sign();
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation(params.name() + " signing failed");
        }
    }

    static boolean verify(AlgorithmParams params, CryptoKeyState key, byte[] signatureBytes, byte[] data,
            InterpreterOps ops) {
        key.requireUsage("verify", params.name());
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        try {
            if (AlgorithmParams.HMAC.equals(params.name())) {
                return MessageDigest.isEqual(mac(key).doFinal(data), signatureBytes);
            }
            final var signature = signature(params, key);
            signature.initVerify((PublicKey) key.getKey());
            signature.update(data);
            return signature.verify(signatureBytes);
        } catch (SignatureException malformed) {
            return false;
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation(params.name() + " verification failed");
        }
    }

    private static Mac mac(CryptoKeyState key) throws GeneralSecurityException {
        final var mac = Mac.getInstance(AlgorithmParams.macName(key.getAlgorithm().hash()));
        mac.init(new SecretKeySpec(key.getKey().getEncoded(), mac.getAlgorithm()));
        return mac;
    }

    private static Signature signature(AlgorithmParams params, CryptoKeyState key) throws GeneralSecurityException {
        final var keyHash = key.getAlgorithm().hash();
        return switch (params.name()) {
            case AlgorithmParams.RSASSA -> Signature.getInstance(compact(keyHash) + "withRSA");
            case AlgorithmParams.RSA_PSS -> {
                final var salt = params.unsigned("saltLength");
                final var signature = Signature.getInstance("RSASSA-PSS");
                signature.setParameter(new PSSParameterSpec(keyHash, "MGF1", new MGF1ParameterSpec(keyHash), (int) salt,
                        PSSParameterSpec.TRAILER_FIELD_BC));
                yield signature;
            }
            case AlgorithmParams.ECDSA -> Signature.getInstance(compact(params.hash()) + "withECDSAinP1363Format");
            default -> Signature.getInstance("Ed25519");
        };
    }

    private static String compact(String hash) {
        return hash.replace("-", "");
    }

    static byte[] crypt(boolean encrypt, AlgorithmParams params, CryptoKeyState key, byte[] data, InterpreterOps ops) {
        key.requireUsage(encrypt ? "encrypt" : "decrypt", params.name());
        return cipher(encrypt, params, key, data, ops);
    }

    static byte[] cipher(boolean encrypt, AlgorithmParams params, CryptoKeyState key, byte[] data, InterpreterOps ops) {
        if (!key.getAlgorithm().name().equals(params.name())) {
            throw WebCryptoException.invalidAccess("The key is a " + key.getAlgorithm().name() + " key");
        }
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        if (AlgorithmParams.AES_KW.equals(params.name())) {
            return AesCipher.keyWrap(encrypt, key, data);
        }
        if (!AlgorithmParams.RSA_OAEP.equals(params.name())) {
            return AesCipher.crypt(encrypt, params, key, data);
        }
        final var hash = key.getAlgorithm().hash();
        final var label = params.optionalBytes("label");
        try {
            final var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, key.getKey(),
                    new OAEPParameterSpec(hash, "MGF1", new MGF1ParameterSpec(hash),
                            label == null ? PSource.PSpecified.DEFAULT : new PSource.PSpecified(label)));
            return cipher.doFinal(data);
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation("RSA-OAEP " + (encrypt ? "encryption" : "decryption") + " failed");
        }
    }

    static byte[] deriveBits(AlgorithmParams params, CryptoKeyState key, Long lengthBits, InterpreterOps ops) {
        key.requireUsage("deriveBits", params.name());
        return derive(params, key, lengthBits, ops);
    }

    static byte[] derive(AlgorithmParams params, CryptoKeyState key, Long lengthBits, InterpreterOps ops) {
        if (!key.getAlgorithm().name().equals(params.name())) {
            throw WebCryptoException.invalidAccess("The key is a " + key.getAlgorithm().name() + " key");
        }
        InterpreterOps.paceWork(ops, KEY_OPERATION_WORK);
        return switch (params.name()) {
            case AlgorithmParams.ECDH, AlgorithmParams.X25519 -> truncate(agree(params, key), lengthBits);
            case AlgorithmParams.HKDF -> hkdf(params, key, requireByteLength(lengthBits));
            default -> pbkdf2(params, key, requireByteLength(lengthBits), ops);
        };
    }

    private static byte[] agree(AlgorithmParams params, CryptoKeyState key) {
        final var peer = params.publicKey();
        if (!"public".equals(peer.getType()) || !peer.getAlgorithm().name().equals(params.name())
                || !java.util.Objects.equals(peer.getAlgorithm().namedCurve(), key.getAlgorithm().namedCurve())) {
            throw WebCryptoException
                    .invalidAccess("The public key must be a " + params.name() + " public key on the same curve");
        }
        try {
            final var agreement = KeyAgreement
                    .getInstance(AlgorithmParams.ECDH.equals(params.name()) ? "ECDH" : "X25519");
            agreement.init(key.getKey());
            agreement.doPhase(peer.getKey(), true);
            final var secret = agreement.generateSecret();
            if (Arrays.equals(secret, new byte[secret.length])) {
                throw WebCryptoException.operation("The shared secret is all zeros");
            }
            return secret;
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation(params.name() + " key agreement failed");
        }
    }

    private static byte[] truncate(byte[] secret, Long lengthBits) {
        if (lengthBits == null) {
            return secret;
        }
        if (lengthBits > (long) secret.length * Byte.SIZE) {
            throw WebCryptoException.operation("length is longer than the shared secret");
        }
        final var bytes = Arrays.copyOf(secret, (int) ((lengthBits + Byte.SIZE - 1) / Byte.SIZE));
        final var unused = (int) (bytes.length * Byte.SIZE - lengthBits);
        if (unused > 0) {
            bytes[bytes.length - 1] &= (byte) (0xFF << unused);
        }
        return bytes;
    }

    private static int requireByteLength(Long lengthBits) {
        if (lengthBits == null || lengthBits % Byte.SIZE != 0) {
            throw WebCryptoException.operation("length must be a multiple of 8");
        }
        return (int) (lengthBits / Byte.SIZE);
    }

    private static byte[] hkdf(AlgorithmParams params, CryptoKeyState key, int length) {
        final var hash = params.hash();
        final var salt = params.bytes("salt");
        final var info = params.bytes("info");
        try {
            final var mac = Mac.getInstance(AlgorithmParams.macName(hash));
            final var hashLength = mac.getMacLength();
            if (length > MAX_HKDF_BLOCKS * hashLength) {
                throw WebCryptoException.operation(
                        "HKDF cannot derive more than " + MAX_HKDF_BLOCKS * hashLength + " bytes with " + hash);
            }
            mac.init(new SecretKeySpec(salt.length == 0 ? new byte[hashLength] : salt, mac.getAlgorithm()));
            final var prk = mac.doFinal(key.getKey().getEncoded());
            mac.init(new SecretKeySpec(prk, mac.getAlgorithm()));
            final var out = new byte[length];
            var previous = new byte[0];
            var block = 1;
            for (var offset = 0; offset < length; offset += hashLength) {
                mac.update(previous);
                mac.update(info);
                mac.update((byte) block++);
                previous = mac.doFinal();
                System.arraycopy(previous, 0, out, offset, Math.min(hashLength, length - offset));
            }
            return out;
        } catch (GeneralSecurityException failed) {
            throw WebCryptoException.operation("HKDF failed");
        }
    }

    private static byte[] pbkdf2(AlgorithmParams params, CryptoKeyState key, int length, InterpreterOps ops) {
        final var hash = params.hash();
        final var salt = params.bytes("salt");
        final var iterations = params.unsigned("iterations");
        if (iterations == 0 || iterations > MAX_ITERATIONS) {
            throw WebCryptoException.operation("PBKDF2 iterations must be between 1 and " + MAX_ITERATIONS);
        }
        if (length == 0) {
            throw WebCryptoException.operation("PBKDF2 length must not be zero");
        }
        return org.ccg.mpp.simplejs.builtins.CryptoMacs.pbkdf2Bytes(AlgorithmParams.macName(hash),
                key.getKey().getEncoded(), salt, (int) iterations, length, ops);
    }
}
