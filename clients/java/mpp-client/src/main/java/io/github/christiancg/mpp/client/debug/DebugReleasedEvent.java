package io.github.christiancg.mpp.client.debug;

public record DebugReleasedEvent(String sessionId, String runId, String reason) implements DebugEvent {
}
