package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class DebugSetBreakpointsResponse extends DebugCoverageResponse {
    private final String procedureName;
    private final long version;
    private final String sourceHash;
    private final List<DebugPlacedBreakpoint> breakpoints;

    public DebugSetBreakpointsResponse(String procedureName, long version, String sourceHash,
            List<DebugPlacedBreakpoint> breakpoints, List<String> nodes) {
        super(OperationType.DEBUG_SET_BREAKPOINTS, "Breakpoints set", nodes);
        this.procedureName = procedureName;
        this.version = version;
        this.sourceHash = sourceHash;
        this.breakpoints = List.copyOf(breakpoints);
    }

    public String getProcedureName() {
        return procedureName;
    }

    public long getVersion() {
        return version;
    }

    public String getSourceHash() {
        return sourceHash;
    }

    public List<DebugPlacedBreakpoint> getBreakpoints() {
        return breakpoints;
    }
}
