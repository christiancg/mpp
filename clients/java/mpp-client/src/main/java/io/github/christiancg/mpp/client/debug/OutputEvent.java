package io.github.christiancg.mpp.client.debug;

public record OutputEvent(String sessionId, String runId, String category, String text) implements DebugEvent {
}
