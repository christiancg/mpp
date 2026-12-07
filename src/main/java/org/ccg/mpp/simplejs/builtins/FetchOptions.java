package org.ccg.mpp.simplejs.builtins;

import java.io.Serial;
import java.util.LinkedHashMap;
import java.util.Map;
import org.ccg.mpp.simplejs.builtins.web.AbortSignalState;
import org.ccg.mpp.simplejs.builtins.web.BodyInit;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.host.TlsSettings;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

record FetchOptions(String url, String method, Map<String, String> headers, byte[] body, TlsSettings tls,
        AbortSignalState signal, java.io.InputStream bodyStream) {
    private static final String CONTENT_TYPE = "content-type";

    static FetchOptions of(JsValue input, JsObject init, InterpreterOps ops, WebApis web) {
        final var base = web.requestState(input);
        final var url = base != null ? base.getUrl() : JsCoercion.toStr(input, ops);
        var method = base != null ? base.getMethod() : "GET";
        Map<String, String> headers = base != null
                ? new LinkedHashMap<>(base.getHeaders().toMap())
                : new LinkedHashMap<>();
        var body = base != null ? base.copyOfBody() : null;
        JsValue streamBody = base != null && web.streamOf(base) != null ? web.streamOf(base) : null;
        var signal = base != null ? web.signalState(base.getSignal()) : null;
        TlsSettings tls = null;
        if (init != null) {
            final var methodValue = member(init, "method", ops);
            if (!(methodValue instanceof JsUndefined)) {
                method = WebApis.normalizeMethod(JsCoercion.toStr(methodValue, ops));
            }
            final var headersValue = member(init, "headers", ops);
            if (!(headersValue instanceof JsUndefined)) {
                headers = new LinkedHashMap<>(web.headerMap(headersValue));
            }
            final var bodyValue = member(init, "body", ops);
            if (web.isReadableStream(bodyValue)) {
                if (!"half".equals(optionalString(init, "duplex", ops))) {
                    throw new InvalidOption("fetch: duplex: 'half' is required when the body is a ReadableStream");
                }
                streamBody = bodyValue;
                body = null;
            } else if (!(bodyValue instanceof JsUndefined)) {
                body = body(bodyValue, headers, ops);
                streamBody = null;
            }
            final var signalValue = member(init, "signal", ops);
            if (signalValue instanceof JsNull) {
                signal = null;
            } else if (!(signalValue instanceof JsUndefined)) {
                signal = web.signalState(signalValue);
                if (signal == null) {
                    throw new InvalidOption("fetch: signal must be an AbortSignal");
                }
            }
            tls = tls(init, ops);
        }
        return new FetchOptions(url, method, headers, body, tls, signal,
                streamBody == null ? null : web.uploadOf(streamBody));
    }

    private static JsValue member(JsObject init, String name, InterpreterOps ops) {
        return ops.getMember(init, new JsString(name));
    }

    private static byte[] body(JsValue value, Map<String, String> headers, InterpreterOps ops) {
        final var extracted = BodyInit.extract(value, ops);
        if (extracted == null) {
            return null;
        }
        if (extracted.contentType() != null && headers.keySet().stream().noneMatch(CONTENT_TYPE::equalsIgnoreCase)) {
            headers.put(CONTENT_TYPE, extracted.contentType());
        }
        return extracted.bytes();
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
        final var value = member(init, key, ops);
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
