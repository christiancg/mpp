package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugConditionStoppedEvent extends DebugStoppedEvent {
    private final String conditionError;

    public DebugConditionStoppedEvent(String sessionId, String runId, Where where, List<Integer> breakpointIds,
            boolean holdsLocks, String conditionError) {
        super(sessionId, runId, where, "breakpoint", breakpointIds, holdsLocks);
        this.conditionError = conditionError;
    }

    public String getConditionError() {
        return conditionError;
    }
}
