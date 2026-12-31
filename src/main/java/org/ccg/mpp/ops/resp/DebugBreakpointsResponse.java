package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public abstract class DebugBreakpointsResponse extends DebugCoverageResponse {
    private final List<DebugPlacedBreakpoint> breakpoints;

    protected DebugBreakpointsResponse(List<DebugPlacedBreakpoint> breakpoints, List<String> nodeIds) {
        super(OperationType.DEBUG_SET_BREAKPOINTS, "Breakpoints set", nodeIds);
        this.breakpoints = List.copyOf(breakpoints);
    }

    public List<DebugPlacedBreakpoint> getBreakpoints() {
        return breakpoints;
    }
}
