package org.ccg.mpp.simplejs.builtins;

import java.io.Serial;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.ccg.mpp.simplejs.builtins.web.BlobState;
import org.ccg.mpp.simplejs.builtins.web.FormDataState;
import org.ccg.mpp.simplejs.builtins.web.NativeObjects;
import org.ccg.mpp.simplejs.builtins.web.SearchParams;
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
        final var headers = headers(init, ops);
        return new FetchOptions(method(init, ops), headers, body(init.get("body"), headers, ops), tls(init, ops));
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

    private static byte[] body(JsValue body, Map<String, String> headers, InterpreterOps ops) {
        final var params = NativeObjects.state(body, SearchParams.class);
        if (params != null) {
            defaultContentType(headers, "application/x-www-form-urlencoded;charset=UTF-8");
            return params.serialize().getBytes(StandardCharsets.UTF_8);
        }
        final var blob = NativeObjects.state(body, BlobState.class);
        if (blob != null) {
            if (!blob.type().isEmpty()) {
                defaultContentType(headers, blob.type());
            }
            return blob.bytes();
        }
        final var form = NativeObjects.state(body, FormDataState.class);
        if (form != null) {
            final var encoded = form.multipart();
            defaultContentType(headers, encoded.contentType());
            return encoded.body();
        }
        return switch (body) {
            case JsUndefined _ -> null;
            case JsTypedArray typed -> copy(typed.getBuffer(), typed.byteOffset(), typed.byteLength());
            case JsDataView view -> copy(view.getBuffer(), view.byteOffset(), view.byteLength());
            case JsArrayBuffer buffer -> copy(buffer, 0, buffer.byteLength());
            default -> JsCoercion.toStr(body, ops).getBytes(StandardCharsets.UTF_8);
        };
    }

    private static void defaultContentType(Map<String, String> headers, String contentType) {
        if (headers.keySet().stream().noneMatch(name -> name.equalsIgnoreCase("content-type"))) {
            headers.put("content-type", contentType);
        }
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
