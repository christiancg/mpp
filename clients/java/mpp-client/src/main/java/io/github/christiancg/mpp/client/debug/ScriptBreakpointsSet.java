package io.github.christiancg.mpp.client.debug;

import java.util.List;

public record ScriptBreakpointsSet(String sourceHash, List<PlacedBreakpoint> breakpoints, List<String> nodeIds) {
    public ScriptBreakpointsSet {
        breakpoints = List.copyOf(breakpoints);
        nodeIds = List.copyOf(nodeIds);
    }
}
