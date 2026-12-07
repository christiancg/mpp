package org.ccg.mpp.simplejs.builtins;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.interfaces.ECKey;
import java.security.interfaces.EdECKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.ccg.mpp.simplejs.builtins.subtle.CryptoKeyState;
import org.ccg.mpp.simplejs.builtins.subtle.Jwk;
import org.ccg.mpp.simplejs.builtins.subtle.WebCryptoException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.PemPrivateKey;
import org.ccg.mpp.simplejs.host.PemPublicKey;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class CryptoSignatures {
    private static final long KEY_OPERATION_WORK = 1L << 16;
    private static final Set<String> SIGNATURE_ENCODINGS = Set.of("hex", "base64", "base64url");

    private CryptoSignatures() {
    }

    private enum Scheme {
        RS256("SHA256withRSA", null, 0), RS384("SHA384withRSA", null, 0), RS512("SHA512withRSA", null, 0), PS256(
                "RSASSA-PSS", "SHA-256", 0), PS384("RSASSA-PSS", "SHA-384", 0), PS512("RSASSA-PSS", "SHA-512",
                        0), ES256("SHA256withECDSAinP1363Format", null, 256), ES384("SHA384withECDSAinP1363Format",
                                null, 384), ES512("SHA512withECDSAinP1363Format", null, 521), EDDSA("Ed25519", null, 0);

        private final String jdkName;
        private final String pssHash;
        private final int curveBits;

        Scheme(String jdkName, String pssHash, int curveBits) {
            this.jdkName = jdkName;
            this.pssHash = pssHash;
            this.curveBits = curveBits;
        }

        static Scheme of(String name, String function) {
            if ("ed25519".equalsIgnoreCase(name)) {
                return EDDSA;
            }
            try {
                return valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                throw new TypeErrorException("crypto." + function + ": unsupported algorithm '" + name
                        + "': expected RS256, RS384, RS512, PS256, PS384, PS512, ES256, ES384, ES512 or EdDSA");
            }
        }

        Signature signature() throws GeneralSecurityException {
            final var signature = Signature.getInstance(jdkName);
            if (pssHash != null) {
                final var saltBytes = Integer.parseInt(pssHash.substring(pssHash.indexOf('-') + 1)) / Byte.SIZE;
                signature.setParameter(new PSSParameterSpec(pssHash, "MGF1", new MGF1ParameterSpec(pssHash), saltBytes,
                        PSSParameterSpec.TRAILER_FIELD_BC));
            }
            return signature;
        }

        void requireFits(Key key, String function) {
            final var algorithm = key.getAlgorithm();
            if (this == EDDSA) {
                if (!(key instanceof EdECKey)) {
                    throw new TypeErrorException(
                            "crypto." + function + ": EdDSA needs an Ed25519 key, not " + algorithm);
                }
                return;
            }
            final var fits = curveBits > 0
                    ? key instanceof ECKey ec && ec.getParams().getCurve().getField().getFieldSize() == curveBits
                    : "RSA".equals(algorithm) || pssHash != null && "RSASSA-PSS".equals(algorithm);
            if (!fits) {
                throw new TypeErrorException("crypto." + function + ": " + name() + " needs "
                        + (curveBits > 0 ? "an EC P-" + curveBits + " key" : "an RSA key") + ", not " + algorithm);
            }
        }
    }

    static JsValue sign(List<JsValue> args, InterpreterOps ops, Intrinsics intrinsics) {
        final var scheme = Scheme.of(JsCoercion.toStr(arg(args, 0), ops), "sign");
        final var key = privateKey(arg(args, 1), ops);
        scheme.requireFits(key, "sign");
        final var data = CryptoBuiltins.bytesOf(arg(args, 2), ops);
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        try {
            final var signature = scheme.signature();
            signature.initSign(key);
            signature.update(data);
            return CryptoBuiltins.encode(signature.sign(), arg(args, 3), ops, intrinsics);
        } catch (GeneralSecurityException refused) {
            throw new TypeErrorException("crypto.sign: " + scheme.name() + " could not sign with this key");
        }
    }

    static JsValue verify(List<JsValue> args, InterpreterOps ops) {
        final var scheme = Scheme.of(JsCoercion.toStr(arg(args, 0), ops), "verify");
        final var key = publicKey(arg(args, 1), ops);
        scheme.requireFits(key, "verify");
        final var data = CryptoBuiltins.bytesOf(arg(args, 2), ops);
        final var signed = signatureBytes(arg(args, 3), arg(args, 4), ops);
        InterpreterOps.paceWork(ops, data.length + KEY_OPERATION_WORK);
        if (signed == null) {
            return JsBoolean.FALSE;
        }
        try {
            final var signature = scheme.signature();
            signature.initVerify(key);
            signature.update(data);
            return JsBoolean.of(signature.verify(signed));
        } catch (SignatureException malformed) {
            return JsBoolean.FALSE;
        } catch (GeneralSecurityException refused) {
            throw new TypeErrorException("crypto.verify: " + scheme.name() + " could not verify with this key");
        }
    }

    private static PrivateKey privateKey(JsValue pem, InterpreterOps ops) {
        if (!(pem instanceof JsString)) {
            return (PrivateKey) objectKey(pem, true, "sign", ops);
        }
        try {
            return PemPrivateKey.parse(pemText(pem, "sign", ops));
        } catch (GeneralSecurityException unreadable) {
            throw new TypeErrorException("crypto.sign: " + unreadable.getMessage().replace(" in the key option", ""));
        }
    }

    private static PublicKey publicKey(JsValue pem, InterpreterOps ops) {
        if (!(pem instanceof JsString)) {
            return (PublicKey) objectKey(pem, false, "verify", ops);
        }
        try {
            return PemPublicKey.parse(pemText(pem, "verify", ops));
        } catch (GeneralSecurityException unreadable) {
            throw new TypeErrorException("crypto.verify: " + unreadable.getMessage());
        }
    }

    private static Key objectKey(JsValue value, boolean wantPrivate, String function, InterpreterOps ops) {
        final Key key;
        if (value instanceof JsObject object && object.getInternalSlot() instanceof CryptoKeyState state) {
            key = state.getKey();
        } else if (JsCoercion.isObject(value)) {
            try {
                key = Jwk.javaKey(value, wantPrivate, ops);
            } catch (WebCryptoException invalid) {
                throw new TypeErrorException("crypto." + function + ": " + invalid.getMessage());
            }
        } else {
            throw new TypeErrorException("crypto." + function + ": the key must be a PEM string, a JWK or a CryptoKey");
        }
        if (wantPrivate ? !(key instanceof PrivateKey) : !(key instanceof PublicKey)) {
            throw new TypeErrorException(
                    "crypto." + function + ": the key must be a " + (wantPrivate ? "private" : "public") + " key");
        }
        return key;
    }

    private static String pemText(JsValue pem, String function, InterpreterOps ops) {
        if (!(pem instanceof JsString)) {
            throw new TypeErrorException("crypto." + function + ": the key must be a PEM string");
        }
        return JsCoercion.toStr(pem, ops);
    }

    private static byte[] signatureBytes(JsValue signature, JsValue requested, InterpreterOps ops) {
        if (signature instanceof JsTypedArray typed) {
            return CryptoBuiltins.bytesOf(typed, ops);
        }
        final var text = JsCoercion.toStr(signature, ops);
        final var encoding = requested instanceof JsUndefined ? "hex" : JsCoercion.toStr(requested, ops);
        if (!SIGNATURE_ENCODINGS.contains(encoding)) {
            throw new TypeErrorException("Unsupported encoding '" + encoding + "': expected hex, base64 or base64url");
        }
        try {
            return switch (encoding) {
                case "base64" -> Base64.getDecoder().decode(text);
                case "base64url" -> Base64.getUrlDecoder().decode(text);
                default -> HexFormat.of().parseHex(text);
            };
        } catch (IllegalArgumentException undecodable) {
            return null;
        }
    }
}
