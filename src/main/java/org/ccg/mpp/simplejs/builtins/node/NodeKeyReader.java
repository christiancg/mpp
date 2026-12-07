package org.ccg.mpp.simplejs.builtins.node;

import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.NodeErrors;
import org.ccg.mpp.simplejs.builtins.subtle.Jwk;
import org.ccg.mpp.simplejs.builtins.subtle.KeyMaterial;
import org.ccg.mpp.simplejs.host.PemPrivateKey;
import org.ccg.mpp.simplejs.host.PemPublicKey;
import org.ccg.mpp.simplejs.values.JsValue;

final class NodeKeyReader {
    static final String SECRET = "secret";
    static final String PUBLIC = "public";
    static final String PRIVATE = "private";
    private static final List<String> ALGORITHMS = List.of("RSA", "EC", "EdDSA", "XDH", "RSASSA-PSS");
    private static final String BEGIN = "-----BEGIN ";
    private static final String DASHES = "-----";
    private static final int PEM_LINE = 64;
    private static final int PEM_FRAME = 32;

    record NodeKey(String type, Key key) {
        NodeKey {
            if (PUBLIC.equals(type)) {
                key = KeyMaterial.onCurve((PublicKey) key);
            }
        }
    }

    private NodeKeyReader() {
    }

    static NodeKey secret(byte[] bytes, Intrinsics intrinsics) {
        if (bytes.length == 0) {
            throw NodeErrors.withCode(intrinsics, "RangeError", "ERR_CRYPTO_INVALID_KEYLEN", "Invalid key length");
        }
        return new NodeKey(SECRET, new SecretKeySpec(bytes, "RAW"));
    }

    static NodeKey derived(NodeKey source, Intrinsics intrinsics) {
        if (PRIVATE.equals(source.type())) {
            return new NodeKey(PUBLIC, KeyMaterial.publicOf((PrivateKey) source.key()));
        }
        if (PUBLIC.equals(source.type())) {
            return source;
        }
        throw invalid(intrinsics, "A secret key cannot be used as an asymmetric key");
    }

    static NodeKey jwk(String kind, JsValue jwk, InterpreterOps ops) {
        final var isPrivate = PRIVATE.equals(kind);
        final var key = Jwk.javaKey(jwk, isPrivate, ops);
        return new NodeKey(isPrivate ? PRIVATE : PUBLIC, key);
    }

    static NodeKey pem(String kind, String text, Intrinsics intrinsics) {
        final var label = label(text);
        if (label == null) {
            throw invalid(intrinsics, "The key is not a PEM block");
        }
        try {
            final var privateBlock = label.endsWith("PRIVATE KEY");
            if ("ENCRYPTED PRIVATE KEY".equals(label)) {
                throw invalid(intrinsics, "Encrypted private keys are not supported; decrypt the key first");
            }
            if (PRIVATE.equals(kind) && !privateBlock) {
                throw invalid(intrinsics, "A " + label + " block is not a private key");
            }
            final var privateKey = privateBlock
                    ? "PRIVATE KEY".equals(label) ? pkcs8(body(text, label)) : PemPrivateKey.parse(text)
                    : null;
            if (privateKey != null) {
                return PRIVATE.equals(kind)
                        ? new NodeKey(PRIVATE, privateKey)
                        : new NodeKey(PUBLIC, KeyMaterial.publicOf(privateKey));
            }
            return new NodeKey(PUBLIC, "PUBLIC KEY".equals(label) ? spki(body(text, label)) : PemPublicKey.parse(text));
        } catch (GeneralSecurityException | IllegalArgumentException unreadable) {
            throw invalid(intrinsics, "The " + label + " could not be read: " + unreadable.getMessage());
        }
    }

    static NodeKey der(String kind, byte[] der, String type, Intrinsics intrinsics) {
        try {
            return switch (type) {
                case "spki" -> new NodeKey(PUBLIC, spki(der));
                case "pkcs8" -> fromPrivate(kind, pkcs8(der));
                case "pkcs1" -> PRIVATE.equals(kind)
                        ? fromPrivate(kind, PemPrivateKey.parse(armor("RSA PRIVATE KEY", der)))
                        : new NodeKey(PUBLIC, PemPublicKey.parse(armor("RSA PUBLIC KEY", der)));
                case "sec1" -> fromPrivate(kind, PemPrivateKey.parse(armor("EC PRIVATE KEY", der)));
                default -> throw NodeErrors.withCode(intrinsics, "TypeError", "ERR_INVALID_ARG_VALUE",
                        "The property 'options.type' is invalid. Received '" + type + "'");
            };
        } catch (GeneralSecurityException | IllegalArgumentException unreadable) {
            throw invalid(intrinsics, "The " + type + " key could not be read: " + unreadable.getMessage());
        }
    }

    static String armor(String label, byte[] der) {
        final var body = Base64.getEncoder().encodeToString(der);
        final var out = new StringBuilder(body.length() + body.length() / PEM_LINE + 2 * label.length() + PEM_FRAME);
        out.append(BEGIN).append(label).append(DASHES).append('\n');
        for (var offset = 0; offset < body.length(); offset += PEM_LINE) {
            out.append(body, offset, Math.min(body.length(), offset + PEM_LINE)).append('\n');
        }
        return out.append("-----END ").append(label).append(DASHES).append('\n').toString();
    }

    private static NodeKey fromPrivate(String kind, PrivateKey key) {
        return PRIVATE.equals(kind) ? new NodeKey(PRIVATE, key) : new NodeKey(PUBLIC, KeyMaterial.publicOf(key));
    }

    private static String label(String text) {
        final var start = text.indexOf(BEGIN);
        if (start < 0) {
            return null;
        }
        final var end = text.indexOf(DASHES, start + BEGIN.length());
        return end < 0 ? null : text.substring(start + BEGIN.length(), end);
    }

    private static byte[] body(String text, String label) {
        final var header = BEGIN + label + DASHES;
        final var start = text.indexOf(header) + header.length();
        final var end = text.indexOf("-----END " + label + DASHES, start);
        if (end < 0) {
            throw new IllegalArgumentException("the END line is missing");
        }
        return Base64.getMimeDecoder().decode(text.substring(start, end).trim());
    }

    private static PublicKey spki(byte[] der) throws GeneralSecurityException {
        GeneralSecurityException last = null;
        for (final var algorithm : ALGORITHMS) {
            try {
                return KeyFactory.getInstance(algorithm).generatePublic(new X509EncodedKeySpec(der));
            } catch (GeneralSecurityException refused) {
                last = refused;
            }
        }
        throw new GeneralSecurityException("unsupported key algorithm", last);
    }

    private static PrivateKey pkcs8(byte[] der) throws GeneralSecurityException {
        GeneralSecurityException last = null;
        for (final var algorithm : ALGORITHMS) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(der));
            } catch (GeneralSecurityException refused) {
                last = refused;
            }
        }
        throw new GeneralSecurityException("unsupported key algorithm", last);
    }

    static RuntimeException invalid(Intrinsics intrinsics, String message) {
        return NodeErrors.withCode(intrinsics, "TypeError", "ERR_INVALID_ARG_VALUE", message);
    }
}
