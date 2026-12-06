package org.ccg.mpp.simplejs.builtins.subtle;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.EdECPrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.interfaces.XECPrivateKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.RSAPrivateCrtKeySpec;
import java.security.spec.RSAPrivateKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.XECPrivateKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class Jwk {
    private static final List<String> STRING_MEMBERS = List.of("kty", "use", "alg", "crv", "x", "y", "d", "n", "e", "p",
            "q", "dp", "dq", "qi", "k");
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final Map<String, String> members;
    private final List<String> keyOps;
    private final Boolean ext;

    private Jwk(Map<String, String> members, List<String> keyOps, Boolean ext) {
        this.members = members;
        this.keyOps = keyOps;
        this.ext = ext;
    }

    static Jwk read(JsValue value, InterpreterOps ops) {
        if (!JsCoercion.isObject(value)) {
            throw new TypeErrorException("A JWK must be an object");
        }
        final var members = new LinkedHashMap<String, String>();
        for (final var name : STRING_MEMBERS) {
            final var member = ops.getMember(value, new JsString(name));
            if (!(member instanceof JsUndefined)) {
                members.put(name, JsCoercion.toStr(member, ops));
            }
        }
        if (!members.containsKey("kty")) {
            throw new TypeErrorException("A JWK needs a kty");
        }
        List<String> keyOps = null;
        final var opsValue = ops.getMember(value, new JsString("key_ops"));
        if (opsValue instanceof JsArray array) {
            keyOps = new ArrayList<>();
            for (final var element : array.getElements()) {
                keyOps.add(JsCoercion.toStr(element, ops));
            }
        }
        final var extValue = ops.getMember(value, new JsString("ext"));
        final var ext = extValue instanceof JsUndefined ? null : JsCoercion.toBoolean(extValue);
        return new Jwk(members, keyOps, ext);
    }

    public static java.security.Key javaKey(JsValue value, boolean wantPrivate, InterpreterOps ops) {
        final var jwk = read(value, ops);
        final var isPrivate = jwk.members.containsKey("d");
        if (wantPrivate != isPrivate) {
            throw new TypeErrorException("The JWK is a " + (isPrivate ? "private" : "public") + " key");
        }
        return switch (jwk.kty()) {
            case "RSA" -> isPrivate ? jwk.rsaPrivate() : jwk.rsaPublic();
            case "EC" -> isPrivate ? jwk.ecPrivate(jwk.require("crv")) : jwk.ecPublic(jwk.require("crv"));
            case "OKP" -> isPrivate ? jwk.okpPrivate(jwk.require("crv")) : jwk.okpPublic(jwk.require("crv"));
            default -> throw new TypeErrorException("Unsupported JWK kty: " + jwk.kty());
        };
    }

    String kty() {
        return members.get("kty");
    }

    String alg() {
        return members.get("alg");
    }

    boolean isPrivate() {
        return members.containsKey("d");
    }

    String require(String name) {
        final var value = members.get(name);
        if (value == null) {
            throw WebCryptoException.data("The JWK is missing '" + name + "'");
        }
        return value;
    }

    byte[] bytes(String name) {
        try {
            return DECODER.decode(require(name));
        } catch (IllegalArgumentException malformed) {
            throw WebCryptoException.data("The JWK member '" + name + "' is not base64url");
        }
    }

    private BigInteger number(String name) {
        return new BigInteger(1, bytes(name));
    }

    void checkUse(String expectedUse, List<String> usages, boolean extractable) {
        if (!usages.isEmpty() && members.containsKey("use") && !expectedUse.equals(members.get("use"))) {
            throw WebCryptoException.data("The JWK use '" + members.get("use") + "' does not allow these usages");
        }
        if (keyOps != null && !new java.util.HashSet<>(keyOps).containsAll(usages)) {
            throw WebCryptoException.data("The JWK key_ops do not include every requested usage");
        }
        if (Boolean.FALSE.equals(ext) && extractable) {
            throw WebCryptoException.data("The JWK is not extractable");
        }
    }

    void checkAlg(String expected) {
        if (members.containsKey("alg") && !members.get("alg").equals(expected)) {
            throw WebCryptoException.data("The JWK alg '" + members.get("alg") + "' does not match " + expected);
        }
    }

    PublicKey rsaPublic() {
        try {
            return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(number("n"), number("e")));
        } catch (GeneralSecurityException invalid) {
            throw WebCryptoException.data("Invalid RSA JWK");
        }
    }

    PrivateKey rsaPrivate() {
        try {
            final var factory = KeyFactory.getInstance("RSA");
            if (!members.containsKey("p")) {
                return factory.generatePrivate(new RSAPrivateKeySpec(number("n"), number("d")));
            }
            return factory.generatePrivate(new RSAPrivateCrtKeySpec(number("n"), number("e"), number("d"), number("p"),
                    number("q"), number("dp"), number("dq"), number("qi")));
        } catch (GeneralSecurityException invalid) {
            throw WebCryptoException.data("Invalid RSA JWK");
        }
    }

    PublicKey ecPublic(String crv) {
        final var spec = Curves.params(crv);
        final var size = Curves.coordinateBytes(spec);
        final var x = bytes("x");
        final var y = bytes("y");
        if (x.length != size || y.length != size) {
            throw WebCryptoException.data("The JWK coordinates have the wrong length for " + crv);
        }
        return Curves.publicKey(new BigInteger(1, x), new BigInteger(1, y), spec,
                ((ECFieldFp) spec.getCurve().getField()).getP());
    }

    PrivateKey ecPrivate(String crv) {
        ecPublic(crv);
        try {
            return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(number("d"), Curves.params(crv)));
        } catch (GeneralSecurityException invalid) {
            throw WebCryptoException.data("Invalid EC JWK");
        }
    }

    PublicKey okpPublic(String crv) {
        requireOkpCurve(crv);
        return Curves.decodeOkp(bytes("x"), crv);
    }

    PrivateKey okpPrivate(String crv) {
        requireOkpCurve(crv);
        final var d = bytes("d");
        if (d.length != Curves.OKP_KEY_BYTES) {
            throw WebCryptoException.data(crv + " private keys are " + Curves.OKP_KEY_BYTES + " bytes");
        }
        try {
            return AlgorithmParams.ED25519.equals(crv)
                    ? KeyFactory.getInstance(crv).generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, d))
                    : KeyFactory.getInstance(crv).generatePrivate(new XECPrivateKeySpec(NamedParameterSpec.X25519, d));
        } catch (GeneralSecurityException invalid) {
            throw WebCryptoException.data("Invalid " + crv + " JWK");
        }
    }

    private static void requireOkpCurve(String crv) {
        if (!AlgorithmParams.ED25519.equals(crv) && !AlgorithmParams.X25519.equals(crv)) {
            throw WebCryptoException.data("Unsupported OKP curve: " + crv);
        }
    }

    static Map<String, JsValue> export(CryptoKeyState state, String alg) {
        final var out = members(state.getKey(), state.getPairedPublic(), state.getAlgorithm().name());
        if (alg != null) {
            out.put("alg", new JsString(alg));
        }
        final var usages = new ArrayList<JsValue>();
        state.getUsages().forEach(usage -> usages.add(new JsString(usage)));
        out.put("key_ops", new JsArray(usages));
        out.put("ext", JsBoolean.of(state.isExtractable()));
        return out;
    }

    static Map<String, JsValue> members(Key key, PublicKey paired, String okpCurve) {
        final var out = new LinkedHashMap<String, JsValue>();
        switch (key) {
            case RSAPublicKey rsa -> {
                out.put("kty", new JsString("RSA"));
                out.put("n", encode(rsa.getModulus()));
                out.put("e", encode(rsa.getPublicExponent()));
            }
            case RSAPrivateCrtKey rsa -> {
                out.put("kty", new JsString("RSA"));
                out.put("n", encode(rsa.getModulus()));
                out.put("e", encode(rsa.getPublicExponent()));
                out.put("d", encode(rsa.getPrivateExponent()));
                out.put("p", encode(rsa.getPrimeP()));
                out.put("q", encode(rsa.getPrimeQ()));
                out.put("dp", encode(rsa.getPrimeExponentP()));
                out.put("dq", encode(rsa.getPrimeExponentQ()));
                out.put("qi", encode(rsa.getCrtCoefficient()));
            }
            case ECPublicKey ec -> ecMembers(out, ec);
            case ECPrivateKey ec -> {
                ecMembers(out, (ECPublicKey) (paired != null ? paired : Curves.publicOf(ec)));
                out.put("d", new JsString(
                        ENCODER.encodeToString(Curves.fixed(ec.getS(), Curves.coordinateBytes(ec.getParams())))));
            }
            case java.security.interfaces.RSAPrivateKey _ -> throw WebCryptoException
                    .operation("An RSA private key without its CRT parameters cannot be exported as a JWK");
            case EdECPrivateKey ed -> okpMembers(out, ed, paired, okpCurve, ed.getBytes().orElseThrow());
            case XECPrivateKey xec -> okpMembers(out, xec, paired, okpCurve, xec.getScalar().orElseThrow());
            case PublicKey okp -> {
                out.put("kty", new JsString("OKP"));
                out.put("crv", new JsString(okpCurve));
                out.put("x", new JsString(ENCODER.encodeToString(Curves.encodeOkp(okp))));
            }
            default -> {
                out.put("kty", new JsString("oct"));
                out.put("k", new JsString(ENCODER.encodeToString(key.getEncoded())));
            }
        }
        return out;
    }

    private static void ecMembers(Map<String, JsValue> out, ECPublicKey ec) {
        final var size = Curves.coordinateBytes(ec.getParams());
        out.put("kty", new JsString("EC"));
        out.put("crv", new JsString(Curves.nameOf(ec.getParams())));
        out.put("x", new JsString(ENCODER.encodeToString(Curves.fixed(ec.getW().getAffineX(), size))));
        out.put("y", new JsString(ENCODER.encodeToString(Curves.fixed(ec.getW().getAffineY(), size))));
    }

    private static void okpMembers(Map<String, JsValue> out, PrivateKey key, PublicKey paired, String okpCurve,
            byte[] privateBytes) {
        final var publicKey = paired != null ? paired : Curves.publicOf(key, privateBytes);
        out.put("kty", new JsString("OKP"));
        out.put("crv", new JsString(okpCurve));
        out.put("x", new JsString(ENCODER.encodeToString(Curves.encodeOkp(publicKey))));
        out.put("d", new JsString(ENCODER.encodeToString(privateBytes)));
    }

    private static JsString encode(BigInteger value) {
        final var bytes = value.toByteArray();
        final var start = bytes.length > 1 && bytes[0] == 0 ? 1 : 0;
        return new JsString(ENCODER.encodeToString(java.util.Arrays.copyOfRange(bytes, start, bytes.length)));
    }
}
