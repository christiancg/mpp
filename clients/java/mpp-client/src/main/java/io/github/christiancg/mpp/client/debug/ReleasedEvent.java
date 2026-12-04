package io.github.christiancg.mpp.client.debug;

public record ReleasedEvent(String sessionId, String runId, String reason) implements DebugEvent {
}
