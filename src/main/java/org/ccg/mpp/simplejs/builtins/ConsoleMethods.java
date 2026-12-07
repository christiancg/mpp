package org.ccg.mpp.simplejs.builtins;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class ConsoleMethods {
    private static final String DEFAULT_LABEL = "default";
    private static final double NANOS_PER_MILLI = 1_000_000.0;
    private static final List<String> PLAIN = List.of("log", "info", "warn", "error", "debug", "dir", "dirxml",
            "table");

    private final Consumer<String> sink;
    private final Function<List<JsValue>, String> format;
    private final Map<String, Integer> counts = new HashMap<>();
    private final Map<String, Long> timers = new HashMap<>();
    private int depth;

    private ConsoleMethods(Consumer<String> sink, Function<List<JsValue>, String> format) {
        this.sink = sink;
        this.format = format;
    }

    static void install(JsObject console, Consumer<String> sink, Function<List<JsValue>, String> format) {
        final var methods = new ConsoleMethods(sink, format);
        for (final var name : PLAIN) {
            define(console, name, args -> methods.emit(format.apply(args)));
        }
        define(console, "trace", args -> methods.emit("Trace" + (args.isEmpty() ? "" : ": " + format.apply(args))));
        define(console, "assert", methods::assertion);
        define(console, "count", methods::count);
        define(console, "countReset", methods::countReset);
        define(console, "group", methods::group);
        define(console, "groupCollapsed", methods::group);
        define(console, "groupEnd", methods::groupEnd);
        define(console, "time", methods::time);
        define(console, "timeEnd", args -> methods.elapsed(args, "timeEnd", true));
        define(console, "timeLog", args -> methods.elapsed(args, "timeLog", false));
        define(console, "clear", _ -> {
        });
        define(console, "timeStamp", _ -> {
        });
    }

    private static void define(JsObject console, String name, Consumer<List<JsValue>> body) {
        Intrinsics.defineHidden(console, name, new JsNativeFunction(name, (_, args) -> {
            body.accept(args);
            return JsUndefined.getInstance();
        }));
    }

    private void emit(String line) {
        sink.accept("  ".repeat(depth) + line);
    }

    private String label(List<JsValue> args) {
        return args.isEmpty() || args.getFirst() instanceof JsUndefined
                ? DEFAULT_LABEL
                : JsCoercion.describe(args.getFirst());
    }

    private void assertion(List<JsValue> args) {
        if (!args.isEmpty() && JsCoercion.toBoolean(args.getFirst())) {
            return;
        }
        final var data = args.size() > 1 ? args.subList(1, args.size()) : List.<JsValue>of();
        emit("Assertion failed" + (data.isEmpty() ? "" : ": " + format.apply(data)));
    }

    private void count(List<JsValue> args) {
        final var label = label(args);
        emit(label + ": " + counts.merge(label, 1, Integer::sum));
    }

    private void countReset(List<JsValue> args) {
        final var label = label(args);
        if (counts.remove(label) == null) {
            emit("Count for '" + label + "' does not exist");
        }
    }

    private void time(List<JsValue> args) {
        final var label = label(args);
        if (timers.putIfAbsent(label, System.nanoTime()) != null) {
            emit("Label '" + label + "' already exists for console.time()");
        }
    }

    private void groupEnd(List<JsValue> ignored) {
        depth = Math.max(0, depth - 1);
    }

    private void group(List<JsValue> args) {
        if (!args.isEmpty()) {
            emit(format.apply(args));
        }
        depth++;
    }

    private void elapsed(List<JsValue> args, String method, boolean stop) {
        final var label = label(args);
        final var started = stop ? timers.remove(label) : timers.get(label);
        if (started == null) {
            emit("No such label '" + label + "' for console." + method + "()");
            return;
        }
        final var millis = String.format(Locale.ROOT, "%.3fms", (System.nanoTime() - started) / NANOS_PER_MILLI);
        final var data = !stop && args.size() > 1 ? " " + format.apply(args.subList(1, args.size())) : "";
        emit(label + ": " + millis + data);
    }
}
