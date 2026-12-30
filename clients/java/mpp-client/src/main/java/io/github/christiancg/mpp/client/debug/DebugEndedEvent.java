package io.github.christiancg.mpp.client.debug;

public record DebugEndedEvent(String sessionId, String runId, String outcome) implements DebugEvent {
}
