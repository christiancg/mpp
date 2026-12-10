package org.ccg.mpp.ops.debug;

import java.util.function.Consumer;
import org.ccg.mpp.ops.ScriptRun;
import org.ccg.mpp.simplejs.ModuleReferences;
import org.ccg.mpp.simplejs.debug.DebugTarget;

public final class DebugTargets {
    private DebugTargets() {
    }

    public static DebugTarget forProcedure(ScriptRun run, String procedureName, String source) {
        run.runsProcedure(procedureName);
        return new DebugTarget(run.debugPort(), ModuleReferences.PROCEDURE_SPECIFIER_PREFIX + procedureName, source);
    }

    public static DebugTarget adHoc(ScriptRun run, String source) {
        return new DebugTarget(run.debugPort(), null, source);
    }

    public static Consumer<String> teeConsole(ScriptRun run, Consumer<String> console) {
        return line -> {
            if (console != null) {
                console.accept(line);
            }
            if (run.debugPort().controller() instanceof RunDebugController controller) {
                controller.console(line);
            }
        };
    }
}
