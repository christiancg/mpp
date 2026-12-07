package org.ccg.mpp.simplejs.builtins;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class ConsoleBuiltins {
    private static final int MAX_LINE_CHARS = 1 << 16;
    private static Consumer<String> sink = System.out::println;

    private ConsoleBuiltins() {
    }

    public static void setSink(Consumer<String> newSink) {
        sink = newSink;
    }

    public static JsObject create() {
        return create(sink);
    }

    public static JsObject create(Consumer<String> consoleSink) {
        final var console = new JsObject();
        ConsoleMethods.install(console, consoleSink, ConsoleBuiltins::line);
        return console;
    }

    private static String line(List<JsValue> args) {
        final var line = new StringBuilder();
        for (final var arg : args) {
            if (!line.isEmpty()) {
                line.append(' ');
            }
            appendBounded(line, arg, Collections.newSetFromMap(new IdentityHashMap<>()));
        }
        return line.length() > MAX_LINE_CHARS ? line.substring(0, MAX_LINE_CHARS) : line.toString();
    }

    private static void appendBounded(StringBuilder line, JsValue value, Set<JsArray> enclosing) {
        if (line.length() > MAX_LINE_CHARS) {
            return;
        }
        if (value instanceof JsSymbol symbol) {
            line.append("Symbol(").append(symbol.getDescription() == null ? "" : symbol.getDescription()).append(')');
            return;
        }
        if (!(value instanceof JsArray array)) {
            line.append(JsCoercion.describe(value));
            return;
        }
        if (enclosing.size() >= NativeDepth.MAX || !enclosing.add(array)) {
            return;
        }
        appendElements(line, array, enclosing);
        enclosing.remove(array);
    }

    private static void appendElements(StringBuilder line, JsArray array, Set<JsArray> enclosing) {
        final var elements = array.getElements();
        for (var i = 0; i < elements.size() && line.length() <= MAX_LINE_CHARS; i++) {
            if (i > 0) {
                line.append(',');
            }
            final var element = elements.get(i);
            if (!(element instanceof JsNull) && !(element instanceof JsUndefined)) {
                appendBounded(line, element, enclosing);
            }
        }
    }
}
