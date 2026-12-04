package org.ccg.mpp.simplejs.internal.debug;

import java.util.function.Function;
import org.ccg.mpp.simplejs.debug.DebugEvaluationException;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

final class LogMessage {
    private LogMessage() {
    }

    static String render(String template, Function<String, JsValue> evaluator) {
        final var rendered = new StringBuilder();
        var cursor = 0;
        while (cursor < template.length()) {
            final var open = template.indexOf('{', cursor);
            final var close = open < 0 ? -1 : template.indexOf('}', open + 1);
            if (open < 0 || close < 0) {
                rendered.append(template, cursor, template.length());
                break;
            }
            rendered.append(template, cursor, open);
            rendered.append(interpolate(template.substring(open + 1, close), evaluator));
            cursor = close + 1;
        }
        return rendered.toString();
    }

    private static String interpolate(String expression, Function<String, JsValue> evaluator) {
        try {
            final var value = evaluator.apply(expression);
            return value instanceof JsString text ? text.getValue() : ValuePreview.text(value);
        } catch (DebugEvaluationException failure) {
            return "{" + failure.errorName() + ": " + failure.getMessage() + "}";
        }
    }
}
