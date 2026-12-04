package org.ccg.mpp.unit.simplejs.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.ccg.mpp.simplejs.debug.PausedRun;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.debug.ScopeView;
import org.ccg.mpp.simplejs.debug.VariableView;

final class InspectionProbe {
    final List<PausedRun> pauses = new ArrayList<>();

    private InspectionProbe() {
    }

    static ScriptedController inspecting(InspectionProbe probe, Consumer<PausedRun> inspection) {
        return new ScriptedController(run -> {
            probe.pauses.add(run);
            inspection.accept(run);
            return ResumeCommand.CONTINUE;
        });
    }

    static InspectionProbe create() {
        return new InspectionProbe();
    }

    static ScopeView scope(PausedRun run, int frameId, String name) {
        return run.scopes(frameId).stream().filter(scope -> scope.name().equals(name)).findFirst().orElseThrow();
    }

    static VariableView variable(List<VariableView> variables, String name) {
        return variables.stream().filter(variable -> variable.name().equals(name)).findFirst().orElseThrow();
    }

    static List<String> names(List<VariableView> variables) {
        return variables.stream().map(VariableView::name).toList();
    }

    static List<VariableView> scopeVariables(PausedRun run, int frameId, String scope) {
        return run.variables(scope(run, frameId, scope).variablesReference(), null, 0, 0);
    }
}
