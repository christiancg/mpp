package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.util.Base64;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsString;

final class Base64Functions {
    private static final int LATIN1_MAX = 0xFF;

    private Base64Functions() {
    }

    static JsNativeFunction btoa(WebApis web) {
        return WebApis.unaryFunction("btoa", (_, args) -> {
            final var text = JsCoercion.toStr(arg(args, 0), web.ops);
            final var bytes = new byte[text.length()];
            for (var i = 0; i < text.length(); i++) {
                final var c = text.charAt(i);
                if (c > LATIN1_MAX) {
                    throw invalidCharacter(web, "btoa: the string contains characters outside of the Latin1 range");
                }
                bytes[i] = (byte) c;
            }
            return new JsString(Base64.getEncoder().encodeToString(bytes));
        });
    }

    static JsNativeFunction atob(WebApis web) {
        return WebApis.unaryFunction("atob", (_, args) -> {
            var text = JsCoercion.toStr(arg(args, 0), web.ops).replaceAll("[\\t\\n\\f\\r ]", "");
            if (text.length() % 4 == 0 && text.endsWith("=")) {
                text = text.substring(0, text.length() - (text.endsWith("==") ? 2 : 1));
            }
            if (text.length() % 4 == 1 || !text.matches("[A-Za-z0-9+/]*")) {
                throw invalidCharacter(web, "atob: the string to be decoded is not correctly encoded");
            }
            final var bytes = Base64.getDecoder().decode(text + "==".substring(0, (4 - text.length() % 4) % 4));
            final var out = new StringBuilder(bytes.length);
            for (final var b : bytes) {
                out.append((char) (b & LATIN1_MAX));
            }
            return new JsString(out.toString());
        });
    }

    private static JsThrowException invalidCharacter(WebApis web, String message) {
        final var error = web.intrinsics.makeError("Error", message);
        error.set("name", new JsString("InvalidCharacterError"));
        return new JsThrowException(error);
    }
}
