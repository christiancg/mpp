package org.ccg.mpp.simplejs.builtins.node;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.interfaces.ECKey;
import java.security.interfaces.RSAKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.RSAKeyGenParameterSpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.builtins.node.NodeKeyReader.NodeKey;
import org.ccg.mpp.simplejs.builtins.subtle.KeyMaterial;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

final class NodeKeys {
    static final int MIN_MODULUS = 1024;
    static final int MAX_MODULUS = 4096;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long KEY_PAIR_WORK = 1L << 20;
    private static final Map<String, String> CURVES = Map.of("prime256v1", "secp256r1", "p-256", "secp256r1",
            "secp256r1", "secp256r1", "secp384r1", "secp384r1", "p-384", "secp384r1", "secp521r1", "secp521r1", "p-521",
            "secp521r1");
    private static final Map<String, String> NODE_CURVES = Map.of("P-256", "prime256v1", "P-384", "secp384r1", "P-521",
            "secp521r1");

    private NodeKeys() {
    }

    static String asymmetricType(Key key) {
        return switch (key.getAlgorithm()) {
            case "RSA" -> "rsa";
            case "RSASSA-PSS" -> "rsa-pss";
            case "EC" -> "ec";
            default -> {
                final var curve = KeyMaterial.okpCurve(key);
                yield (curve == null ? key.getAlgorithm() : curve).toLowerCase(Locale.ROOT);
            }
        };
    }

    static JsObject info(NodeKey key, Intrinsics intrinsics) {
        final var out = plain(intrinsics);
        out.set("type", new JsString(key.type()));
        if (NodeKeyReader.SECRET.equals(key.type())) {
            out.set("symmetricKeySize", new JsNumber(key.key().getEncoded().length));
            return out;
        }
        out.set("asymmetricKeyType", new JsString(asymmetricType(key.key())));
        final var details = plain(intrinsics);
        if (key.key() instanceof RSAKey rsa) {
            details.set("modulusLength", new JsNumber(rsa.getModulus().bitLength()));
            final var exponent = switch (key.key()) {
                case RSAPublicKey pub -> pub.getPublicExponent();
                case RSAPrivateCrtKey crt -> crt.getPublicExponent();
                default -> BigInteger.ZERO;
            };
            details.set("publicExponent", new JsBigInt(exponent));
        } else if (key.key() instanceof ECKey ec) {
            final var name = KeyMaterial.namedCurve(ec);
            details.set("namedCurve", new JsString(NODE_CURVES.getOrDefault(name, name)));
        }
        out.set("asymmetricKeyDetails", details);
        return out;
    }

    static JsValue export(NodeKey key, String format, String type, InterpreterOps ops, Intrinsics intrinsics) {
        if ("jwk".equals(format)) {
            final var out = plain(intrinsics);
            jwk(key).forEach(out::set);
            return out;
        }
        if (NodeKeyReader.SECRET.equals(key.type())) {
            return BufferBuiltins.wrap(key.key().getEncoded(), ops, intrinsics);
        }
        final var expected = NodeKeyReader.PUBLIC.equals(key.type()) ? "spki" : "pkcs8";
        if (!expected.equals(type)) {
            throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_INVALID_ARG_VALUE",
                    "The property 'options.type' is invalid: only '" + expected + "' is supported for a " + key.type()
                            + " key. Received '" + type + "'");
        }
        final var der = key.key().getEncoded();
        return switch (format) {
            case "pem" -> new JsString(
                    NodeKeyReader.armor(NodeKeyReader.PUBLIC.equals(key.type()) ? "PUBLIC KEY" : "PRIVATE KEY", der));
            case "der" -> BufferBuiltins.wrap(der, ops, intrinsics);
            default -> throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_INVALID_ARG_VALUE",
                    "The property 'options.format' must be one of: 'pem', 'der', 'jwk'. Received '" + format + "'");
        };
    }

    static boolean equal(NodeKey left, NodeKey right) {
        return left.type().equals(right.type()) && MessageDigest.isEqual(material(left), material(right));
    }

    private static byte[] material(NodeKey key) {
        if (NodeKeyReader.SECRET.equals(key.type())) {
            return key.key().getEncoded();
        }
        final var text = new StringBuilder();
        new TreeMap<>(jwk(key)).forEach((name, value) -> text.append(name).append('=')
                .append(value instanceof JsString string ? string.getValue() : "").append(';'));
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, JsValue> jwk(NodeKey key) {
        if (!NodeKeyReader.SECRET.equals(key.type())) {
            return KeyMaterial.jwk(key.key());
        }
        final var members = new LinkedHashMap<String, JsValue>();
        members.put("kty", new JsString("oct"));
        members.put("k", new JsString(Base64.getUrlEncoder().withoutPadding().encodeToString(key.key().getEncoded())));
        return members;
    }

    static NodeKey[] generate(String type, double modulusLength, double publicExponent, String namedCurve,
            InterpreterOps ops, Intrinsics intrinsics) {
        try {
            final KeyPairGenerator generator;
            switch (type) {
                case "rsa", "rsa-pss" -> {
                    final var bits = (int) modulusLength;
                    if (bits != modulusLength || bits < MIN_MODULUS || bits > MAX_MODULUS) {
                        throw NodeErrors.outOfRange(intrinsics, "options.modulusLength",
                                ">= " + MIN_MODULUS + " && <= " + MAX_MODULUS, Double.toString(modulusLength));
                    }
                    generator = KeyPairGenerator.getInstance("rsa".equals(type) ? "RSA" : "RSASSA-PSS");
                    generator.initialize(new RSAKeyGenParameterSpec(bits, BigInteger.valueOf((long) publicExponent)),
                            RANDOM);
                }
                case "ec" -> {
                    final var curve = namedCurve == null ? null : CURVES.get(namedCurve.toLowerCase(Locale.ROOT));
                    if (curve == null) {
                        throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_CRYPTO_INVALID_CURVE",
                                "Invalid EC curve name");
                    }
                    generator = KeyPairGenerator.getInstance("EC");
                    generator.initialize(new ECGenParameterSpec(curve), RANDOM);
                }
                case "ed25519", "x25519" -> {
                    generator = KeyPairGenerator.getInstance("ed25519".equals(type) ? "Ed25519" : "X25519");
                    generator.initialize(
                            "ed25519".equals(type) ? NamedParameterSpec.ED25519 : NamedParameterSpec.X25519, RANDOM);
                }
                default -> throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_INVALID_ARG_VALUE",
                        "The argument 'type' must be a supported key type. Received '" + type + "'");
            }
            InterpreterOps.paceWork(ops, KEY_PAIR_WORK);
            final var pair = generator.generateKeyPair();
            return new NodeKey[]{new NodeKey(NodeKeyReader.PUBLIC, pair.getPublic()),
                    new NodeKey(NodeKeyReader.PRIVATE, pair.getPrivate())};
        } catch (GeneralSecurityException refused) {
            throw NodeErrors.withCode(intrinsics, "Error", "ERR_CRYPTO_OPERATION_FAILED",
                    "Key pair generation failed: " + refused.getMessage());
        }
    }

    private static JsObject plain(Intrinsics intrinsics) {
        final var object = new JsObject();
        object.setProto(intrinsics.proto(Proto.OBJECT));
        return object;
    }
}
