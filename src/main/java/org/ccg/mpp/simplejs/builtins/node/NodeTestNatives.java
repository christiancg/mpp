package org.ccg.mpp.simplejs.builtins.node;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;
import static org.ccg.mpp.simplejs.builtins.node.NodeNatives.function;

import java.util.List;
import java.util.function.Consumer;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.RunResources;
import org.ccg.mpp.simplejs.host.ScriptDoubles;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class NodeTestNatives {
    private static final double NANOS_PER_MILLI = 1_000_000.0;

    private NodeTestNatives() {
    }

    static void install(JsObject natives, HostBindings host, RunResources runResources) {
        function(natives, "runsTests", _ -> JsBoolean.of(host != null && host.runsTests()));
        function(natives, "register", args -> {
            runResources.testRun().register(arg(args, 0));
            return JsUndefined.getInstance();
        });
        function(natives, "consoleLines", _ -> new JsNumber(runResources.consoleLinesEmitted()));
        function(natives, "installFetchDouble", args -> install(arg(args, 0), runResources.doubles()::setFetchHandler));
        function(natives, "installNetDouble", args -> install(arg(args, 0), runResources.doubles()::setNetHandler));
        function(natives, "installResourceDouble", args -> installResource(runResources.doubles(), args));
        function(natives, "redact", args -> new JsString(
                cut(runResources.redaction().apply(JsCoercion.toStr(arg(args, 0), null)), maxMessageChars(host))));
        function(natives, "now", _ -> new JsNumber(System.nanoTime() / NANOS_PER_MILLI));
    }

    private static JsValue installResource(ScriptDoubles doubles, List<JsValue> args) {
        final var name = JsCoercion.toStr(arg(args, 0), null);
        if (JsCoercion.toBoolean(arg(args, 2))) {
            doubles.setResource(name, arg(args, 1));
        } else {
            doubles.clearResource(name);
        }
        return JsUndefined.getInstance();
    }

    private static String cut(String text, int max) {
        return max > 0 && text.length() > max ? text.substring(0, max) : text;
    }

    private static int maxMessageChars(HostBindings host) {
        final var limits = host == null ? null : host.limits();
        return limits == null ? ResourceLimits.DEFAULT_MAX_LOG_LINE_CHARS : limits.maxLogLineChars();
    }

    private static JsValue install(JsValue handler, Consumer<JsValue> target) {
        target.accept(InterpreterUtils.isCallable(handler) ? handler : null);
        return JsUndefined.getInstance();
    }
}
