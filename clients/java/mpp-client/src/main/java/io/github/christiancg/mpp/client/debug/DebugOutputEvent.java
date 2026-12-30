package io.github.christiancg.mpp.client.debug;

public record DebugOutputEvent(String sessionId, String runId, String category, String text) implements DebugEvent {
}
