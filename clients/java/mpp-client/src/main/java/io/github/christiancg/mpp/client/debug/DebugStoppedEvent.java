package io.github.christiancg.mpp.client.debug;

import java.util.List;
import java.util.Optional;

public record DebugStoppedEvent(String sessionId, String runId, String nodeId, String kind, String procedureName,
        String reason, List<Integer> breakpointIds, String module, int line, int column, boolean holdsLocks,
        Optional<String> errorName, Optional<String> errorMessage,
        Optional<String> conditionError) implements DebugEvent {
    public DebugStoppedEvent {
        breakpointIds = List.copyOf(breakpointIds);
    }
}
