package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugSetBreakpointsResponse extends DebugBreakpointsResponse {
    private final String procedureName;
    private final long version;
    private final String sourceHash;

    public DebugSetBreakpointsResponse(String procedureName, long version, String sourceHash,
            List<DebugPlacedBreakpoint> breakpoints, List<String> nodeIds) {
        super(breakpoints, nodeIds);
        this.procedureName = procedureName;
        this.version = version;
        this.sourceHash = sourceHash;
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
}
