package org.ccg.mpp.simplejs.debug;

public interface DebugController {
    BreakpointTable breakpoints();

    boolean pauseOnThrow();

    boolean pauseRequested();

    ResumeCommand paused(PausedRun run);

    void logpoint(String module, int line, String text);
}
