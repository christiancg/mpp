package org.ccg.mpp.unit.simplejs.debug;

import java.util.Map;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.debug.DebugController;
import org.ccg.mpp.simplejs.debug.DebugPort;
import org.ccg.mpp.simplejs.debug.DebugTarget;
import org.ccg.mpp.simplejs.host.CancellationToken;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;

final class DebugRuns {
    static final String MAIN = "procedures/main";
    private static final SimpleJs SIMPLE_JS = new SimpleJs();

    private DebugRuns() {
    }

    static ScriptResult run(String source, DebugController controller) {
        return run(source, controller, Map.of(), ResourceLimits.unlimited());
    }

    static ScriptResult run(String source, DebugController controller, Map<String, String> procedures) {
        return run(source, controller, procedures, ResourceLimits.unlimited());
    }

    static ScriptResult run(String source, DebugController controller, Map<String, String> procedures,
            ResourceLimits limits) {
        return run(source, attachedPort(controller), procedures, limits, null);
    }

    static ScriptResult run(String source, DebugPort port, Map<String, String> procedures, ResourceLimits limits,
            CancellationToken cancellation) {
        final var host = new DebugHost(limits, new DebugTarget(port, MAIN, source), procedures, cancellation, null);
        return SIMPLE_JS.run(SIMPLE_JS.compile(source, false), host);
    }

    static ScriptResult runAdHoc(String source, DebugController controller, Map<String, String> procedures) {
        final var host = new DebugHost(ResourceLimits.unlimited(),
                new DebugTarget(attachedPort(controller), null, null), procedures, null, null);
        return SIMPLE_JS.run(SIMPLE_JS.compile(source, false), host);
    }

    static DebugPort attachedPort(DebugController controller) {
        final var port = new DebugPort();
        if (controller != null) {
            port.attach(controller);
        }
        return port;
    }

    static double number(ScriptResult result) {
        return result.getValue().asJsonNumber().getValue().doubleValue();
    }
}
