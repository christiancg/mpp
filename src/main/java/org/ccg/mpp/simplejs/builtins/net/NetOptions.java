package org.ccg.mpp.simplejs.builtins.net;

import java.io.Serial;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.host.TlsSettings;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

record NetOptions(String host, int port, boolean tls, TlsSettings tlsSettings) {
    private static final int MAX_PORT = 65_535;

    static NetOptions connectOptions(JsValue value, InterpreterOps ops) {
        if (!(value instanceof JsObject options)) {
            throw new InvalidOption("net.connect expects an options object with host and port");
        }
        if (!(options.get("host") instanceof JsString host) || host.getValue().isBlank()) {
            throw new InvalidOption("net.connect: host must be a non-empty string");
        }
        return new NetOptions(unbracketed(host.getValue().trim()), port(options.get("port")),
                JsCoercion.toBoolean(options.get("tls")), tlsSettings(options, ops));
    }

    static TlsSettings tlsSettings(JsValue value, InterpreterOps ops) {
        if (value instanceof JsUndefined) {
            return new TlsSettings(null, null, true);
        }
        if (!(value instanceof JsObject options)) {
            throw new InvalidOption("net: TLS options must be an object");
        }
        final var rejectUnauthorized = options.get("rejectUnauthorized");
        final var cert = optionalString(options, "cert", ops);
        final var key = optionalString(options, "key", ops);
        if ((cert == null) != (key == null)) {
            throw new InvalidOption("net: cert and key must be given together");
        }
        return new TlsSettings(optionalString(options, "serverName", ops), optionalString(options, "ca", ops),
                rejectUnauthorized instanceof JsUndefined || JsCoercion.toBoolean(rejectUnauthorized), cert, key);
    }

    private static int port(JsValue value) {
        if (value instanceof JsNumber number) {
            final var port = number.getValue();
            if (port >= 1 && port <= MAX_PORT && port == Math.rint(port)) {
                return (int) port;
            }
        }
        throw new InvalidOption("net.connect: port must be an integer from 1 to " + MAX_PORT);
    }

    private static String optionalString(JsObject options, String key, InterpreterOps ops) {
        final var value = options.get(key);
        if (value instanceof JsUndefined) {
            return null;
        }
        if (!(value instanceof JsString)) {
            throw new InvalidOption("net: " + key + " must be a string");
        }
        return JsCoercion.toStr(value, ops);
    }

    private static String unbracketed(String host) {
        return host.length() > 1 && host.charAt(0) == '[' && host.charAt(host.length() - 1) == ']'
                ? host.substring(1, host.length() - 1)
                : host;
    }

    static final class InvalidOption extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        InvalidOption(String message) {
            super(message);
        }
    }
}
