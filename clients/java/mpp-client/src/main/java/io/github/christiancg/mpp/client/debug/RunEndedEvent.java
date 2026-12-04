package io.github.christiancg.mpp.client.debug;

public record RunEndedEvent(String sessionId, String runId, String outcome) implements DebugEvent {
}
