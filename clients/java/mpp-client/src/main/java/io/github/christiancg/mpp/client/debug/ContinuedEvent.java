package io.github.christiancg.mpp.client.debug;

public record ContinuedEvent(String sessionId, String runId) implements DebugEvent {
}
