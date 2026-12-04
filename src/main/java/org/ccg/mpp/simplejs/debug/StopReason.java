package org.ccg.mpp.simplejs.debug;

import java.util.List;

public record StopReason(StopKind kind, List<Integer> breakpointIds, String errorName, String errorMessage,
        String conditionError) {
    public StopReason {
        breakpointIds = List.copyOf(breakpointIds);
    }

    public static StopReason of(StopKind kind) {
        return new StopReason(kind, List.of(), null, null, null);
    }

    public static StopReason breakpoint(int id, String conditionError) {
        return new StopReason(StopKind.BREAKPOINT, List.of(id), null, null, conditionError);
    }

    public static StopReason exception(String errorName, String errorMessage) {
        return new StopReason(StopKind.EXCEPTION, List.of(), errorName, errorMessage, null);
    }
}
