package org.ccg.mpp.simplejs.builtins;

import java.io.Serial;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.ccg.mpp.simplejs.host.TlsSettings;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

record FetchOptions(String method, Map<String, String> headers, byte[] body, TlsSettings tls) {

    static FetchOptions of(JsObject init, InterpreterOps ops) {
        if (init == null) {
            return new FetchOptions("GET", Map.of(), null, null);
        }
        return new FetchOptions(method(init, ops), headers(init, ops), body(init.get("body"), ops), tls(init, ops));
    }

    private static String method(JsObject init, InterpreterOps ops) {
        return init.has("method") ? JsCoercion.toStr(init.get("method"), ops).toUpperCase(Locale.ROOT) : "GET";
    }

    private static Map<String, String> headers(JsObject init, InterpreterOps ops) {
        final var headers = new LinkedHashMap<String, String>();
        if (init.get("headers") instanceof JsObject object) {
            for (final var key : object.keys()) {
                headers.put(key, JsCoercion.toStr(object.get(key), ops));
            }
        }
        return headers;
    }

    private static byte[] body(JsValue body, InterpreterOps ops) {
        return switch (body) {
            case JsUndefined _ -> null;
            case JsTypedArray typed -> copy(typed.getBuffer(), typed.byteOffset(), typed.byteLength());
            case JsDataView view -> copy(view.getBuffer(), view.byteOffset(), view.byteLength());
            case JsArrayBuffer buffer -> copy(buffer, 0, buffer.byteLength());
            default -> JsCoercion.toStr(body, ops).getBytes(StandardCharsets.UTF_8);
        };
    }

    private static byte[] copy(JsArrayBuffer buffer, int offset, int length) {
        if (buffer.isDetached()) {
            throw new InvalidOption("fetch: the body's ArrayBuffer is detached");
        }
        return Arrays.copyOfRange(buffer.getBytes(), offset, offset + length);
    }

    private static TlsSettings tls(JsObject init, InterpreterOps ops) {
        final var ca = optionalString(init, "ca", ops);
        final var cert = optionalString(init, "cert", ops);
        final var key = optionalString(init, "key", ops);
        if ((cert == null) != (key == null)) {
            throw new InvalidOption("fetch: cert and key must be given together");
        }
        return ca == null && cert == null ? null : new TlsSettings(null, ca, true, cert, key);
    }

    private static String optionalString(JsObject init, String key, InterpreterOps ops) {
        final var value = init.get(key);
        if (value instanceof JsUndefined) {
            return null;
        }
        if (!(value instanceof JsString)) {
            throw new InvalidOption("fetch: " + key + " must be a string");
        }
        return JsCoercion.toStr(value, ops);
    }

    static final class InvalidOption extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        InvalidOption(String message) {
            super(message);
        }
    }
}
