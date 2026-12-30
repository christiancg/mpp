package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugScriptBreakpointsResponse extends DebugBreakpointsResponse {
    private final String sourceHash;

    public DebugScriptBreakpointsResponse(String sourceHash, List<DebugPlacedBreakpoint> breakpoints,
            List<String> nodeIds) {
        super(breakpoints, nodeIds);
        this.sourceHash = sourceHash;
    }

    public String getSourceHash() {
        return sourceHash;
    }
}
