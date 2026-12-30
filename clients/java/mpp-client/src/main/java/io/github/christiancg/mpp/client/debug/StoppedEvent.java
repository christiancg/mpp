package io.github.christiancg.mpp.client.debug;

import java.util.List;
import java.util.Optional;

public record StoppedEvent(String sessionId, String runId, String node, String kind, String procedureName,
        String reason, List<Integer> breakpointIds, String module, int line, int column, boolean holdsLocks,
        Optional<String> exceptionName, Optional<String> exceptionMessage,
        Optional<String> conditionError) implements DebugEvent {
    public StoppedEvent {
        breakpointIds = List.copyOf(breakpointIds);
    }
}
