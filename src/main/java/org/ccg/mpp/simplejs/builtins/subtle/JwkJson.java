package org.ccg.mpp.simplejs.builtins.subtle;

import java.util.Map;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

final class JwkJson {
    private static final int FIRST_PRINTABLE = 0x20;

    private JwkJson() {
    }

    static String write(Map<String, JsValue> members) {
        final var json = new StringBuilder("{");
        members.forEach((name, value) -> {
            if (json.length() > 1) {
                json.append(',');
            }
            string(json, name);
            json.append(':');
            value(json, value);
        });
        return json.append('}').toString();
    }

    private static void value(StringBuilder json, JsValue value) {
        switch (value) {
            case JsString text -> string(json, text.getValue());
            case JsBoolean bool -> json.append(bool.getValue());
            case JsArray array -> {
                json.append('[');
                var first = true;
                for (final var element : array.getElements()) {
                    if (!first) {
                        json.append(',');
                    }
                    first = false;
                    value(json, element);
                }
                json.append(']');
            }
            default -> json.append("null");
        }
    }

    private static void string(StringBuilder json, String text) {
        json.append('"');
        for (var index = 0; index < text.length(); index++) {
            final var c = text.charAt(index);
            if (c == '"' || c == '\\') {
                json.append('\\').append(c);
            } else if (c < FIRST_PRINTABLE) {
                json.append(String.format("\\u%04x", (int) c));
            } else {
                json.append(c);
            }
        }
        json.append('"');
    }
}
