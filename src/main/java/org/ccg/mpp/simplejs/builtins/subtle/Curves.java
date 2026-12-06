package org.ccg.mpp.simplejs.builtins.subtle;

import java.io.Serial;
import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.EdECPublicKey;
import java.security.interfaces.XECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPublicKeySpec;
import java.util.Arrays;
import java.util.Map;

final class Curves {
    static final int OKP_KEY_BYTES = 32;
    private static final int UNCOMPRESSED = 0x04;
    private static final int COMPRESSED_EVEN = 0x02;
    private static final int COMPRESSED_ODD = 0x03;
    private static final int TOP_BIT = 0x80;
    private static final int LOW_SEVEN_BITS = 0x7F;
    private static final Map<String, String> JDK_CURVES = Map.of("P-256", "secp256r1", "P-384", "secp384r1", "P-521",
            "secp521r1");
    private static final BigInteger THREE = BigInteger.valueOf(3);
    private static final BigInteger FOUR = BigInteger.valueOf(4);

    private Curves() {
    }

    static String jdkName(String namedCurve) {
        final var jdk = JDK_CURVES.get(namedCurve);
        if (jdk == null) {
            throw WebCryptoException.notSupported("Unsupported namedCurve: " + namedCurve);
        }
        return jdk;
    }

    static ECParameterSpec params(String namedCurve) {
        try {
            final var parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec(jdkName(namedCurve)));
            return parameters.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException missing) {
            throw WebCryptoException.notSupported("Unsupported namedCurve: " + namedCurve);
        }
    }

    static String nameOf(ECParameterSpec spec) {
        final var bits = spec.getCurve().getField().getFieldSize();
        return switch (bits) {
            case 256 -> "P-256";
            case 384 -> "P-384";
            case 521 -> "P-521";
            default -> throw WebCryptoException.notSupported("Unsupported curve of " + bits + " bits");
        };
    }

    static int coordinateBytes(ECParameterSpec spec) {
        return (spec.getCurve().getField().getFieldSize() + Byte.SIZE - 1) / Byte.SIZE;
    }

    static byte[] fixed(BigInteger value, int length) {
        final var magnitude = value.toByteArray();
        if (magnitude.length == length) {
            return magnitude;
        }
        final var out = new byte[length];
        final var copy = Math.min(magnitude.length, length);
        System.arraycopy(magnitude, magnitude.length - copy, out, length - copy, copy);
        return out;
    }

    static byte[] encodePoint(ECPublicKey key) {
        final var size = coordinateBytes(key.getParams());
        final var out = new byte[1 + 2 * size];
        out[0] = UNCOMPRESSED;
        System.arraycopy(fixed(key.getW().getAffineX(), size), 0, out, 1, size);
        System.arraycopy(fixed(key.getW().getAffineY(), size), 0, out, 1 + size, size);
        return out;
    }

    static PublicKey decodePoint(byte[] raw, String namedCurve) {
        final var spec = params(namedCurve);
        final var size = coordinateBytes(spec);
        final var prime = ((ECFieldFp) spec.getCurve().getField()).getP();
        final BigInteger x;
        final BigInteger y;
        if (raw.length == 1 + 2 * size && raw[0] == UNCOMPRESSED) {
            x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 1 + size));
            y = new BigInteger(1, Arrays.copyOfRange(raw, 1 + size, raw.length));
        } else if (raw.length == 1 + size && (raw[0] == COMPRESSED_EVEN || raw[0] == COMPRESSED_ODD)) {
            x = new BigInteger(1, Arrays.copyOfRange(raw, 1, raw.length));
            y = decompress(x, raw[0] == COMPRESSED_ODD, spec, prime);
        } else {
            throw WebCryptoException.data("Invalid " + namedCurve + " public point");
        }
        return publicKey(x, y, spec, prime);
    }

    static PublicKey publicKey(BigInteger x, BigInteger y, ECParameterSpec spec, BigInteger prime) {
        if (x.signum() < 0 || y.signum() < 0 || x.compareTo(prime) >= 0 || y.compareTo(prime) >= 0
                || !onCurve(x, y, spec, prime)) {
            throw WebCryptoException.data("The point is not on the curve");
        }
        try {
            return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec));
        } catch (GeneralSecurityException invalid) {
            throw WebCryptoException.data("Invalid EC public key");
        }
    }

    private static boolean onCurve(BigInteger x, BigInteger y, ECParameterSpec spec, BigInteger prime) {
        final var curve = spec.getCurve();
        final var left = y.multiply(y).mod(prime);
        final var right = x.pow(3).add(curve.getA().multiply(x)).add(curve.getB()).mod(prime);
        return left.equals(right);
    }

    private static BigInteger decompress(BigInteger x, boolean odd, ECParameterSpec spec, BigInteger prime) {
        final var curve = spec.getCurve();
        final var rhs = x.pow(3).add(curve.getA().multiply(x)).add(curve.getB()).mod(prime);
        if (!prime.mod(FOUR).equals(THREE)) {
            throw WebCryptoException.notSupported("Point decompression is not supported on this curve");
        }
        var y = rhs.modPow(prime.add(BigInteger.ONE).divide(FOUR), prime);
        if (!y.multiply(y).mod(prime).equals(rhs)) {
            throw WebCryptoException.data("The point is not on the curve");
        }
        if (y.testBit(0) != odd) {
            y = prime.subtract(y);
        }
        return y;
    }

    static PublicKey publicOf(java.security.interfaces.ECPrivateKey key) {
        final var spec = key.getParams();
        final var prime = ((ECFieldFp) spec.getCurve().getField()).getP();
        final var point = multiply(spec.getGenerator(), key.getS(), spec.getCurve().getA(), prime);
        return publicKey(point.getAffineX(), point.getAffineY(), spec, prime);
    }

    private static ECPoint multiply(ECPoint base, BigInteger scalar, BigInteger a, BigInteger prime) {
        var result = ECPoint.POINT_INFINITY;
        for (var bit = scalar.bitLength() - 1; bit >= 0; bit--) {
            result = add(result, result, a, prime);
            if (scalar.testBit(bit)) {
                result = add(result, base, a, prime);
            }
        }
        return result;
    }

    private static ECPoint add(ECPoint p, ECPoint q, BigInteger a, BigInteger prime) {
        if (p.equals(ECPoint.POINT_INFINITY)) {
            return q;
        }
        if (q.equals(ECPoint.POINT_INFINITY)) {
            return p;
        }
        final BigInteger slope;
        if (p.getAffineX().equals(q.getAffineX())) {
            if (!p.getAffineY().equals(q.getAffineY()) || p.getAffineY().signum() == 0) {
                return ECPoint.POINT_INFINITY;
            }
            final var numerator = p.getAffineX().pow(2).multiply(THREE).add(a);
            slope = numerator.multiply(p.getAffineY().shiftLeft(1).modInverse(prime)).mod(prime);
        } else {
            final var numerator = q.getAffineY().subtract(p.getAffineY());
            slope = numerator.multiply(q.getAffineX().subtract(p.getAffineX()).modInverse(prime)).mod(prime);
        }
        final var x = slope.pow(2).subtract(p.getAffineX()).subtract(q.getAffineX()).mod(prime);
        final var y = slope.multiply(p.getAffineX().subtract(x)).subtract(p.getAffineY()).mod(prime);
        return new ECPoint(x, y);
    }

    static byte[] encodeOkp(PublicKey key) {
        if (key instanceof EdECPublicKey ed) {
            final var y = littleEndian(ed.getPoint().getY());
            if (ed.getPoint().isXOdd()) {
                y[OKP_KEY_BYTES - 1] |= (byte) TOP_BIT;
            }
            return y;
        }
        return littleEndian(((XECPublicKey) key).getU());
    }

    static PublicKey decodeOkp(byte[] raw, String algorithm) {
        if (raw.length != OKP_KEY_BYTES) {
            throw WebCryptoException.data(algorithm + " public keys are " + OKP_KEY_BYTES + " bytes");
        }
        final var bytes = raw.clone();
        final var xOdd = (bytes[OKP_KEY_BYTES - 1] & TOP_BIT) != 0;
        bytes[OKP_KEY_BYTES - 1] &= (byte) LOW_SEVEN_BITS;
        final var value = new BigInteger(1, reversed(bytes));
        try {
            final var factory = KeyFactory.getInstance(algorithm);
            return AlgorithmParams.ED25519.equals(algorithm)
                    ? factory.generatePublic(
                            new EdECPublicKeySpec(NamedParameterSpec.ED25519, new EdECPoint(xOdd, value)))
                    : factory.generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, value));
        } catch (GeneralSecurityException invalid) {
            throw WebCryptoException.data("Invalid " + algorithm + " public key");
        }
    }

    static PublicKey publicOf(PrivateKey key, byte[] privateBytes) {
        try {
            final var generator = KeyPairGenerator.getInstance(key.getAlgorithm());
            generator.initialize(key instanceof java.security.interfaces.EdECPrivateKey
                    ? NamedParameterSpec.ED25519
                    : NamedParameterSpec.X25519, new FixedRandom(privateBytes));
            return generator.generateKeyPair().getPublic();
        } catch (GeneralSecurityException unavailable) {
            throw WebCryptoException.operation("Could not derive the public key");
        }
    }

    private static byte[] littleEndian(BigInteger value) {
        return reversed(fixed(value, OKP_KEY_BYTES));
    }

    private static byte[] reversed(byte[] bytes) {
        final var out = new byte[bytes.length];
        for (var index = 0; index < bytes.length; index++) {
            out[index] = bytes[bytes.length - 1 - index];
        }
        return out;
    }

    private static final class FixedRandom extends SecureRandom {
        @Serial
        private static final long serialVersionUID = 1L;

        private final byte[] seed;

        private FixedRandom(byte[] seed) {
            this.seed = seed.clone();
        }

        @Override
        public void nextBytes(byte[] bytes) {
            System.arraycopy(seed, 0, bytes, 0, Math.min(seed.length, bytes.length));
        }
    }
}
