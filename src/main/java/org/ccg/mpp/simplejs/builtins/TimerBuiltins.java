package org.ccg.mpp.simplejs.builtins;

import java.util.List;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.GlobalSink;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsFunction;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class TimerBuiltins {
    private TimerBuiltins() {
    }

    public static final List<String> NAMES = List.of("setTimeout", "setInterval", "clearTimeout", "clearInterval");

    public static void install(GlobalSink global, EventLoop eventLoop, Invoker invoker) {
        define(global, "setTimeout", schedule("setTimeout", eventLoop, invoker, false));
        define(global, "setInterval", schedule("setInterval", eventLoop, invoker, true));
        define(global, "clearTimeout", clear("clearTimeout", eventLoop));
        define(global, "clearInterval", clear("clearInterval", eventLoop));
    }

    private static JsNativeFunction schedule(String name, EventLoop eventLoop, Invoker invoker, boolean repeat) {
        return new JsNativeFunction(name, (_, args) -> {
            final var callback = args.isEmpty() ? JsUndefined.getInstance() : args.getFirst();
            if (!(callback instanceof JsFunction) && !(callback instanceof JsNativeFunction)) {
                throw new TypeErrorException(name + " callback is not a function");
            }
            final var delay = args.size() > 1 ? (long) JsCoercion.toNumber(args.get(1)) : 0L;
            final var extraArgs = args.size() > 2 ? List.copyOf(args.subList(2, args.size())) : List.<JsValue>of();
            final var id = eventLoop.setTimer(() -> invoker.call(callback, JsUndefined.getInstance(), extraArgs), delay,
                    repeat);
            return new JsNumber(id);
        });
    }

    private static JsNativeFunction clear(String name, EventLoop eventLoop) {
        return new JsNativeFunction(name, (_, args) -> {
            if (!args.isEmpty() && args.getFirst() instanceof JsNumber id) {
                eventLoop.clearTimer((long) id.getValue());
            }
            return JsUndefined.getInstance();
        });
    }

    private static void define(GlobalSink global, String name, JsValue value) {
        global.declareBuiltin(name, value);
    }
}
