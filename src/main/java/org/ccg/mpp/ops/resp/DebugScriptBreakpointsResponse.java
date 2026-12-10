package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugScriptBreakpointsResponse extends DebugBreakpointsResponse {
    private final String scriptHash;

    public DebugScriptBreakpointsResponse(String scriptHash, List<DebugPlacedBreakpoint> breakpoints,
            List<String> nodes) {
        super(breakpoints, nodes);
        this.scriptHash = scriptHash;
    }

    public String getScriptHash() {
        return scriptHash;
    }
}
