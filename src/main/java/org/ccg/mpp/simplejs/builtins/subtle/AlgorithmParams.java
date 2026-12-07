package org.ccg.mpp.simplejs.builtins.subtle;

import java.math.BigInteger;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class AlgorithmParams {
    static final String RSASSA = "RSASSA-PKCS1-v1_5";
    static final String RSA_PSS = "RSA-PSS";
    static final String RSA_OAEP = "RSA-OAEP";
    static final String ECDSA = "ECDSA";
    static final String ECDH = "ECDH";
    static final String ED25519 = "Ed25519";
    static final String X25519 = "X25519";
    static final String AES_CTR = "AES-CTR";
    static final String AES_CBC = "AES-CBC";
    static final String AES_GCM = "AES-GCM";
    static final String AES_KW = "AES-KW";
    static final String HMAC = "HMAC";
    static final String HKDF = "HKDF";
    static final String PBKDF2 = "PBKDF2";
    static final List<String> DIGESTS = List.of("SHA-1", "SHA-256", "SHA-384", "SHA-512");
    static final List<String> RSA = List.of(RSASSA, RSA_PSS, RSA_OAEP);
    static final List<String> AES = List.of(AES_CTR, AES_CBC, AES_GCM, AES_KW);
    private static final List<String> ALL = List.of(RSASSA, RSA_PSS, RSA_OAEP, ECDSA, ECDH, ED25519, X25519, AES_CTR,
            AES_CBC, AES_GCM, AES_KW, HMAC, HKDF, PBKDF2, "SHA-1", "SHA-256", "SHA-384", "SHA-512");
    private static final Map<String, List<String>> SUPPORTED = Map.of("digest", DIGESTS, "generateKey",
            List.of(RSASSA, RSA_PSS, RSA_OAEP, ECDSA, ECDH, ED25519, X25519, AES_CTR, AES_CBC, AES_GCM, AES_KW, HMAC),
            "importKey",
            List.of(RSASSA, RSA_PSS, RSA_OAEP, ECDSA, ECDH, ED25519, X25519, AES_CTR, AES_CBC, AES_GCM, AES_KW, HMAC,
                    HKDF, PBKDF2),
            "sign", List.of(RSASSA, RSA_PSS, ECDSA, ED25519, HMAC), "encrypt",
            List.of(RSA_OAEP, AES_CTR, AES_CBC, AES_GCM), "deriveBits", List.of(ECDH, X25519, HKDF, PBKDF2), "wrapKey",
            List.of(RSA_OAEP, AES_CTR, AES_CBC, AES_GCM, AES_KW), "get key length",
            List.of(AES_CTR, AES_CBC, AES_GCM, AES_KW, HMAC, HKDF, PBKDF2));

    private static final double TWO_TO_32 = 4_294_967_296.0;

    private final String name;
    private final JsValue raw;
    private final InterpreterOps ops;

    private AlgorithmParams(String name, JsValue raw, InterpreterOps ops) {
        this.name = name;
        this.raw = raw;
        this.ops = ops;
    }

    static AlgorithmParams normalize(JsValue algorithm, String operation, InterpreterOps ops) {
        final JsValue nameValue;
        if (algorithm instanceof JsString text) {
            nameValue = text;
        } else if (JsCoercion.isObject(algorithm)) {
            nameValue = ops.getMember(algorithm, new JsString("name"));
            if (nameValue instanceof JsUndefined) {
                throw new TypeErrorException("Algorithm: name is missing");
            }
        } else {
            throw new TypeErrorException("Algorithm must be a string or an object with a name");
        }
        final var requested = JsCoercion.toStr(nameValue, ops);
        final var canonical = ALL.stream().filter(known -> known.equalsIgnoreCase(requested)).findFirst()
                .orElseThrow(() -> WebCryptoException.notSupported("Unrecognized algorithm name: " + requested));
        final var lookup = "verify".equals(operation)
                ? "sign"
                : "decrypt".equals(operation) ? "encrypt" : "unwrapKey".equals(operation) ? "wrapKey" : operation;
        if (!SUPPORTED.get(lookup).contains(canonical)) {
            throw WebCryptoException.notSupported(canonical + " does not support " + operation);
        }
        return new AlgorithmParams(canonical, algorithm instanceof JsString ? null : algorithm, ops);
    }

    String name() {
        return name;
    }

    JsValue member(String key) {
        return raw == null ? JsUndefined.getInstance() : ops.getMember(raw, new JsString(key));
    }

    boolean has(String key) {
        return !(member(key) instanceof JsUndefined);
    }

    private JsValue required(String key) {
        final var value = member(key);
        if (value instanceof JsUndefined) {
            throw new TypeErrorException(name + ": " + key + " is required");
        }
        return value;
    }

    String hash() {
        return normalize(required("hash"), "digest", ops).name();
    }

    byte[] bytes(String key) {
        final var bytes = WebApis.bufferSource(required(key));
        if (bytes == null) {
            throw new TypeErrorException(name + ": " + key + " must be an ArrayBuffer, a TypedArray or a DataView");
        }
        return bytes;
    }

    byte[] optionalBytes(String key) {
        return has(key) ? bytes(key) : null;
    }

    long unsigned(String key) {
        return toUnsigned(required(key));
    }

    Long optionalUnsigned(String key) {
        final var value = member(key);
        return value instanceof JsUndefined || value instanceof JsNull ? null : toUnsigned(value);
    }

    private long toUnsigned(JsValue value) {
        final var number = JsCoercion.toNumber(value, ops);
        if (!Double.isFinite(number)) {
            return 0;
        }
        final var truncated = Math.signum(number) * Math.floor(Math.abs(number));
        final var wrapped = (long) (truncated % TWO_TO_32);
        return wrapped < 0 ? wrapped + (long) TWO_TO_32 : wrapped;
    }

    String namedCurve() {
        return JsCoercion.toStr(required("namedCurve"), ops);
    }

    BigInteger publicExponent() {
        return new BigInteger(1, bytes("publicExponent"));
    }

    CryptoKeyState publicKey() {
        final var key = "public";
        final var value = required(key);
        if (value instanceof JsObject object && object.getInternalSlot() instanceof CryptoKeyState state) {
            return state;
        }
        throw new TypeErrorException(name + ": " + key + " must be a CryptoKey");
    }

    static String macName(String hash) {
        return "Hmac" + hash.replace("-", "").toUpperCase(Locale.ROOT);
    }

    static int blockBits(String hash) {
        return "SHA-384".equals(hash) || "SHA-512".equals(hash) ? 1024 : 512;
    }
}
