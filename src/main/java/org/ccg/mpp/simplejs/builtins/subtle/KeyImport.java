package org.ccg.mpp.simplejs.builtins.subtle;

import static org.ccg.mpp.simplejs.builtins.subtle.AlgorithmParams.ECDH;
import static org.ccg.mpp.simplejs.builtins.subtle.AlgorithmParams.ECDSA;
import static org.ccg.mpp.simplejs.builtins.subtle.AlgorithmParams.ED25519;
import static org.ccg.mpp.simplejs.builtins.subtle.AlgorithmParams.HKDF;
import static org.ccg.mpp.simplejs.builtins.subtle.AlgorithmParams.HMAC;
import static org.ccg.mpp.simplejs.builtins.subtle.AlgorithmParams.PBKDF2;
import static org.ccg.mpp.simplejs.builtins.subtle.AlgorithmParams.X25519;

import java.io.Serial;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECKey;
import java.security.interfaces.RSAKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.values.JsValue;

final class KeyImport {
    private static final List<Integer> AES_BYTES = List.of(16, 24, 32);

    private KeyImport() {
    }

    static CryptoKeyState importKey(String format, JsValue keyData, AlgorithmParams algorithm, boolean extractable,
            List<String> usages, InterpreterOps ops) {
        final var name = algorithm.name();
        final CryptoKeyState state;
        if ("jwk".equals(format)) {
            state = fromJwk(Jwk.read(keyData, ops), algorithm, extractable, usages);
        } else {
            final var bytes = WebApis.bufferSource(keyData);
            if (bytes == null) {
                throw new TypeErrorException("keyData must be an ArrayBuffer, a TypedArray or a DataView");
            }
            state = switch (format) {
                case "raw" -> fromRaw(bytes, algorithm, extractable, usages);
                case "spki" -> asymmetric(publicFrom(bytes, name), null, algorithm, extractable, usages);
                case "pkcs8" -> asymmetric(privateFrom(bytes, name), null, algorithm, extractable, usages);
                default -> throw new TypeErrorException("Unsupported key format: " + format);
            };
        }
        KeyUsages.requireNonEmpty(state.getUsages(), state.getType());
        return state;
    }

    static CryptoKeyState importRaw(byte[] bytes, AlgorithmParams algorithm, boolean extractable, List<String> usages) {
        final var state = fromRaw(bytes, algorithm, extractable, usages);
        KeyUsages.requireNonEmpty(state.getUsages(), state.getType());
        return state;
    }

    private static CryptoKeyState fromRaw(byte[] bytes, AlgorithmParams algorithm, boolean extractable,
            List<String> usages) {
        final var name = algorithm.name();
        return switch (name) {
            case ECDSA, ECDH ->
                asymmetric(Curves.decodePoint(bytes, algorithm.namedCurve()), null, algorithm, extractable, usages);
            case ED25519, X25519 -> asymmetric(Curves.decodeOkp(bytes, name), null, algorithm, extractable, usages);
            case HMAC -> hmac(bytes, algorithm, extractable, usages);
            case HKDF, PBKDF2 -> {
                if (extractable) {
                    throw WebCryptoException.syntax(name + " keys cannot be extractable");
                }
                yield secret(bytes, KeyAlgorithm.named(name), false, usages);
            }
            default -> {
                if (AlgorithmParams.RSA.contains(name)) {
                    throw WebCryptoException.notSupported("RSA keys cannot be imported as raw");
                }
                if (!AES_BYTES.contains(bytes.length)) {
                    throw WebCryptoException.data("AES keys are 16, 24 or 32 bytes, not " + bytes.length);
                }
                yield secret(bytes, KeyAlgorithm.secret(name, bytes.length * Byte.SIZE), extractable, usages);
            }
        };
    }

    private static CryptoKeyState hmac(byte[] bytes, AlgorithmParams algorithm, boolean extractable,
            List<String> usages) {
        final var hash = algorithm.hash();
        if (bytes.length == 0) {
            throw WebCryptoException.data("An HMAC key cannot be empty");
        }
        var bits = bytes.length * Byte.SIZE;
        final var requested = algorithm.optionalUnsigned("length");
        if (requested != null) {
            if (requested > bits || requested <= bits - Byte.SIZE) {
                throw WebCryptoException.data("The HMAC length does not match the key data");
            }
            bits = requested.intValue();
        }
        return secret(bytes, KeyAlgorithm.hmac(hash, bits), extractable, usages);
    }

    private static CryptoKeyState secret(byte[] bytes, KeyAlgorithm algorithm, boolean extractable,
            List<String> usages) {
        KeyUsages.requireAllowed(usages, KeyUsages.secretUsages(algorithm.name()), algorithm.name());
        final Key key = bytes.length == 0 ? new EmptySecret() : new SecretKeySpec(bytes, algorithm.name());
        return new CryptoKeyState("secret", extractable, algorithm, usages, key, null);
    }

    static CryptoKeyState asymmetric(Key key, PublicKey paired, AlgorithmParams algorithm, boolean extractable,
            List<String> usages) {
        final var name = algorithm.name();
        final var type = key instanceof PrivateKey ? "private" : "public";
        KeyUsages.requireAllowed(usages, KeyUsages.allowed(name, type), name);
        final KeyAlgorithm keyAlgorithm;
        if (AlgorithmParams.RSA.contains(name)) {
            requireFamily(key instanceof RSAKey, name);
            final var rsa = (RSAKey) key;
            final var exponent = key instanceof RSAPublicKey pub
                    ? pub.getPublicExponent()
                    : key instanceof java.security.interfaces.RSAPrivateCrtKey crt
                            ? crt.getPublicExponent()
                            : java.math.BigInteger.ZERO;
            keyAlgorithm = KeyAlgorithm.rsa(name, rsa.getModulus().bitLength(), exponent, algorithm.hash());
        } else if (ECDSA.equals(name) || ECDH.equals(name)) {
            requireFamily(key instanceof ECKey, name);
            final var actual = Curves.nameOf(((ECKey) key).getParams());
            if (!actual.equals(algorithm.namedCurve())) {
                throw WebCryptoException.data("The key is on " + actual + ", not " + algorithm.namedCurve());
            }
            keyAlgorithm = KeyAlgorithm.curve(name, actual);
        } else {
            requireFamily(okpName(key).equals(name), name);
            keyAlgorithm = KeyAlgorithm.named(name);
        }
        return new CryptoKeyState(type, extractable, keyAlgorithm, usages, key, paired);
    }

    private static void requireFamily(boolean matches, String name) {
        if (!matches) {
            throw WebCryptoException.data("The key data is not a " + name + " key");
        }
    }

    private static String okpName(Key key) {
        return key instanceof java.security.interfaces.EdECKey
                ? ED25519
                : key instanceof java.security.interfaces.XECKey ? X25519 : "";
    }

    private static PublicKey publicFrom(byte[] bytes, String name) {
        try {
            return KeyFactory.getInstance(factoryName(name)).generatePublic(new X509EncodedKeySpec(bytes));
        } catch (GeneralSecurityException | ClassCastException invalid) {
            throw WebCryptoException.data("Invalid SubjectPublicKeyInfo for " + name);
        }
    }

    private static PrivateKey privateFrom(byte[] bytes, String name) {
        try {
            return KeyFactory.getInstance(factoryName(name)).generatePrivate(new PKCS8EncodedKeySpec(bytes));
        } catch (GeneralSecurityException | ClassCastException invalid) {
            throw WebCryptoException.data("Invalid PKCS #8 key for " + name);
        }
    }

    private static String factoryName(String name) {
        return switch (name) {
            case ECDSA, ECDH -> "EC";
            case ED25519, X25519 -> name;
            default -> {
                if (!AlgorithmParams.RSA.contains(name)) {
                    throw WebCryptoException.notSupported(name + " keys are secret: use raw or jwk");
                }
                yield "RSA";
            }
        };
    }

    private static CryptoKeyState fromJwk(Jwk jwk, AlgorithmParams algorithm, boolean extractable,
            List<String> usages) {
        final var name = algorithm.name();
        if (HKDF.equals(name) || PBKDF2.equals(name)) {
            throw WebCryptoException.notSupported(name + " keys can only be imported as raw");
        }
        final var isPrivate = jwk.isPrivate();
        if (AlgorithmParams.RSA.contains(name)) {
            requireKty(jwk, "RSA");
            jwk.checkUse(AlgorithmParams.RSA_OAEP.equals(name) ? "enc" : "sig", usages, extractable);
            jwk.checkAlg(JwkAlgs.rsa(name, algorithm.hash()));
            final Key key = isPrivate ? jwk.rsaPrivate() : jwk.rsaPublic();
            return asymmetric(key, isPrivate ? jwk.rsaPublic() : null, algorithm, extractable, usages);
        }
        if (ECDSA.equals(name) || ECDH.equals(name)) {
            requireKty(jwk, "EC");
            jwk.checkUse(ECDSA.equals(name) ? "sig" : "enc", usages, extractable);
            final var crv = jwk.require("crv");
            if (!crv.equals(algorithm.namedCurve())) {
                throw WebCryptoException.data("The JWK crv " + crv + " does not match " + algorithm.namedCurve());
            }
            final var publicKey = jwk.ecPublic(crv);
            final Key key = isPrivate ? jwk.ecPrivate(crv) : publicKey;
            return asymmetric(key, isPrivate ? publicKey : null, algorithm, extractable, usages);
        }
        if (ED25519.equals(name) || X25519.equals(name)) {
            requireKty(jwk, "OKP");
            if (!name.equals(jwk.require("crv"))) {
                throw WebCryptoException.data("The JWK crv does not match " + name);
            }
            jwk.checkUse(ED25519.equals(name) ? "sig" : "enc", usages, extractable);
            if (ED25519.equals(name)) {
                jwk.checkAlg(JwkAlgs.okp(name, jwk.alg()));
            }
            final var publicKey = jwk.okpPublic(name);
            final Key key = isPrivate ? jwk.okpPrivate(name) : publicKey;
            return asymmetric(key, isPrivate ? publicKey : null, algorithm, extractable, usages);
        }
        requireKty(jwk, "oct");
        final var bytes = jwk.bytes("k");
        jwk.checkUse(HMAC.equals(name) ? "sig" : "enc", usages, extractable);
        if (HMAC.equals(name)) {
            jwk.checkAlg(JwkAlgs.hmac(algorithm.hash()));
            return hmac(bytes, algorithm, extractable, usages);
        }
        if (!AES_BYTES.contains(bytes.length)) {
            throw WebCryptoException.data("AES keys are 16, 24 or 32 bytes, not " + bytes.length);
        }
        jwk.checkAlg(JwkAlgs.aes(name, bytes.length * Byte.SIZE));
        return secret(bytes, KeyAlgorithm.secret(name, bytes.length * Byte.SIZE), extractable, usages);
    }

    private static void requireKty(Jwk jwk, String expected) {
        if (!expected.equals(jwk.kty())) {
            throw WebCryptoException.data("The JWK kty must be " + expected + ", not " + jwk.kty());
        }
    }

    private static final class EmptySecret implements javax.crypto.SecretKey {
        @Serial
        private static final long serialVersionUID = 1L;

        @Override
        public String getAlgorithm() {
            return "RAW";
        }

        @Override
        public String getFormat() {
            return "RAW";
        }

        @Override
        public byte[] getEncoded() {
            return new byte[0];
        }
    }
}
