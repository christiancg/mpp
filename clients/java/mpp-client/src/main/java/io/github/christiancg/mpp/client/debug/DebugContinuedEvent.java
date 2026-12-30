package io.github.christiancg.mpp.client.debug;

public record DebugContinuedEvent(String sessionId, String runId) implements DebugEvent {
}
