package org.ccg.mpp.simplejs.builtins.subtle;

import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECKey;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.EdECKey;
import java.security.interfaces.EdECPrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.XECKey;
import java.security.interfaces.XECPrivateKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECPoint;
import java.security.spec.NamedParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Map;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsValue;

public final class KeyMaterial {
    private KeyMaterial() {
    }

    public static Map<String, JsValue> jwk(Key key) {
        return Jwk.members(key, null, okpCurve(key));
    }

    public static Key keyOf(JsValue value) {
        return value instanceof JsObject object && object.getInternalSlot() instanceof CryptoKeyState state
                ? state.getKey()
                : null;
    }

    public static PublicKey onCurve(PublicKey key) {
        if (!(key instanceof ECPublicKey ec)) {
            return key;
        }
        final var point = ec.getW();
        if (ECPoint.POINT_INFINITY.equals(point)
                || !(ec.getParams().getCurve().getField() instanceof ECFieldFp field)) {
            throw new TypeErrorException("The point is not on the curve");
        }
        try {
            return Curves.publicKey(point.getAffineX(), point.getAffineY(), ec.getParams(), field.getP());
        } catch (WebCryptoException invalid) {
            throw new TypeErrorException(invalid.getMessage());
        }
    }

    public static String namedCurve(ECKey key) {
        return Curves.nameOf(key.getParams());
    }

    public static String okpCurve(Key key) {
        return switch (key) {
            case EdECKey ed -> ed.getParams().getName();
            case XECKey xec when xec.getParams() instanceof NamedParameterSpec named -> named.getName();
            default -> null;
        };
    }

    public static PublicKey publicOf(PrivateKey key) {
        return switch (key) {
            case RSAPrivateCrtKey rsa -> rsaPublic(rsa);
            case ECPrivateKey ec -> Curves.publicOf(ec);
            case EdECPrivateKey ed -> Curves.publicOf(ed, ed.getBytes().orElseThrow());
            case XECPrivateKey xec -> Curves.publicOf(xec, xec.getScalar().orElseThrow());
            default -> throw new TypeErrorException("The public key cannot be derived from this private key");
        };
    }

    private static PublicKey rsaPublic(RSAPrivateCrtKey rsa) {
        try {
            return KeyFactory.getInstance("RSA")
                    .generatePublic(new RSAPublicKeySpec(rsa.getModulus(), rsa.getPublicExponent()));
        } catch (GeneralSecurityException refused) {
            throw new TypeErrorException("The public key cannot be derived: " + refused.getMessage());
        }
    }
}
