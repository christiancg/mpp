package org.ccg.mpp.unit.simplejs.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.ccg.mpp.simplejs.debug.BreakpointSpec;
import org.ccg.mpp.simplejs.debug.BreakpointTable;
import org.ccg.mpp.simplejs.debug.DebugController;
import org.ccg.mpp.simplejs.debug.PausedRun;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.debug.StackFrameView;
import org.ccg.mpp.simplejs.debug.StopReason;

final class ScriptedController implements DebugController {
    record Stop(StopReason reason, StackFrameView frame) {
    }

    private volatile BreakpointTable breakpoints = BreakpointTable.empty();
    private volatile boolean pauseRequested;
    private final Function<PausedRun, ResumeCommand> onPause;
    final List<Stop> stops = new ArrayList<>();
    final List<String> logpoints = new ArrayList<>();

    ScriptedController(Function<PausedRun, ResumeCommand> onPause) {
        this.onPause = onPause;
    }

    static ScriptedController continuing() {
        return new ScriptedController(_ -> ResumeCommand.CONTINUE);
    }

    ScriptedController breakAt(String module, BreakpointSpec... specs) {
        breakpoints = BreakpointTable.of(Map.of(module, List.of(specs)));
        return this;
    }

    void requestPause() {
        pauseRequested = true;
    }

    List<Integer> stoppedLines() {
        return stops.stream().map(stop -> stop.frame().line()).toList();
    }

    List<String> stoppedModules() {
        return stops.stream().map(stop -> stop.frame().module()).toList();
    }

    @Override
    public BreakpointTable breakpoints() {
        return breakpoints;
    }

    @Override
    public boolean pauseOnThrow() {
        return false;
    }

    @Override
    public boolean pauseRequested() {
        return pauseRequested;
    }

    @Override
    public ResumeCommand paused(PausedRun run) {
        pauseRequested = false;
        stops.add(new Stop(run.reason(), run.topFrame()));
        return onPause.apply(run);
    }

    @Override
    public void logpoint(String module, int line, String text) {
        logpoints.add(module + ":" + line + " " + text);
    }

    static BreakpointSpec line(int id, int line) {
        return new BreakpointSpec(id, line, null, null, null);
    }
}
