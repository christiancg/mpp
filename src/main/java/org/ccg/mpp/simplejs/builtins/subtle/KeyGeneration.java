package org.ccg.mpp.simplejs.builtins.subtle;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.List;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;

final class KeyGeneration {
    static final int MAX_MODULUS = 4096;
    private static final int MIN_MODULUS = 1024;
    private static final long KEY_PAIR_WORK = 1L << 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    record Generated(CryptoKeyState secret, CryptoKeyState publicKey, CryptoKeyState privateKey) {
    }

    private KeyGeneration() {
    }

    static Generated generate(AlgorithmParams algorithm, boolean extractable, List<String> usages, InterpreterOps ops) {
        final var name = algorithm.name();
        if (AlgorithmParams.AES.contains(name) || AlgorithmParams.HMAC.equals(name)) {
            KeyUsages.requireAllowed(usages, KeyUsages.secretUsages(name), name);
            final var secret = secret(algorithm, extractable, usages);
            KeyUsages.requireNonEmpty(usages, "secret");
            return new Generated(secret, null, null);
        }
        final var publicUsages = KeyUsages.publicUsages(name);
        final var privateUsages = KeyUsages.privateUsages(name);
        for (final var usage : usages) {
            if (!publicUsages.contains(usage) && !privateUsages.contains(usage)) {
                throw WebCryptoException.syntax("'" + usage + "' is not a valid usage for a " + name + " key pair");
            }
        }
        InterpreterOps.paceWork(ops, KEY_PAIR_WORK);
        final var pair = keyPair(algorithm);
        final var privateKeyUsages = KeyUsages.within(usages, privateUsages);
        KeyUsages.requireNonEmpty(privateKeyUsages, "private");
        final var publicKey = KeyImport.asymmetric(pair.getPublic(), null, algorithm, true,
                KeyUsages.within(usages, publicUsages));
        final var privateKey = KeyImport.asymmetric(pair.getPrivate(), pair.getPublic(), algorithm, extractable,
                privateKeyUsages);
        return new Generated(null, publicKey, privateKey);
    }

    private static CryptoKeyState secret(AlgorithmParams algorithm, boolean extractable, List<String> usages) {
        final var name = algorithm.name();
        final int bits;
        final KeyAlgorithm keyAlgorithm;
        if (AlgorithmParams.HMAC.equals(name)) {
            final var hash = algorithm.hash();
            final var requested = algorithm.optionalUnsigned("length");
            bits = requested == null ? AlgorithmParams.blockBits(hash) : requested.intValue();
            if (bits <= 0) {
                throw WebCryptoException.operation("The HMAC length must be positive");
            }
            keyAlgorithm = KeyAlgorithm.hmac(hash, bits);
        } else {
            bits = (int) algorithm.unsigned("length");
            if (bits != 128 && bits != 192 && bits != 256) {
                throw WebCryptoException.operation("AES keys are 128, 192 or 256 bits, not " + bits);
            }
            keyAlgorithm = KeyAlgorithm.secret(name, bits);
        }
        final var bytes = new byte[(bits + Byte.SIZE - 1) / Byte.SIZE];
        RANDOM.nextBytes(bytes);
        return new CryptoKeyState("secret", extractable, keyAlgorithm, usages,
                new javax.crypto.spec.SecretKeySpec(bytes, name), null);
    }

    private static KeyPair keyPair(AlgorithmParams algorithm) {
        final var name = algorithm.name();
        try {
            if (AlgorithmParams.RSA.contains(name)) {
                algorithm.hash();
                final var modulus = algorithm.unsigned("modulusLength");
                if (modulus < MIN_MODULUS || modulus > MAX_MODULUS) {
                    throw WebCryptoException.operation(
                            "modulusLength must be between " + MIN_MODULUS + " and " + MAX_MODULUS + " bits");
                }
                final var generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(new RSAKeyGenParameterSpec((int) modulus, algorithm.publicExponent()), RANDOM);
                return generator.generateKeyPair();
            }
            if (AlgorithmParams.ECDSA.equals(name) || AlgorithmParams.ECDH.equals(name)) {
                final var generator = KeyPairGenerator.getInstance("EC");
                generator.initialize(new ECGenParameterSpec(Curves.jdkName(algorithm.namedCurve())), RANDOM);
                return generator.generateKeyPair();
            }
            final var generator = KeyPairGenerator.getInstance(name);
            generator.initialize(
                    AlgorithmParams.ED25519.equals(name) ? NamedParameterSpec.ED25519 : NamedParameterSpec.X25519,
                    RANDOM);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException refused) {
            throw WebCryptoException.operation("Could not generate a " + name + " key: " + refused.getMessage());
        }
    }
}
