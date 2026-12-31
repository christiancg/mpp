package io.github.christiancg.mpp.client.debug;

import java.util.List;
import java.util.Optional;

public record BreakpointsSet(String procedureName, long version, Optional<String> sourceHash,
        List<PlacedBreakpoint> breakpoints, List<String> nodeIds) {
    public BreakpointsSet {
        breakpoints = List.copyOf(breakpoints);
        nodeIds = List.copyOf(nodeIds);
    }

    public boolean procedureExists() {
        return version >= 0;
    }
}
