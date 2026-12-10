package io.github.christiancg.mpp.client.debug;

import java.util.List;

public record ScriptBreakpointsSet(String scriptHash, List<PlacedBreakpoint> breakpoints, List<String> nodes) {
    public ScriptBreakpointsSet {
        breakpoints = List.copyOf(breakpoints);
        nodes = List.copyOf(nodes);
    }
}
