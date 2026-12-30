package io.github.christiancg.mpp.client.debug;

import io.github.christiancg.mpp.client.Document;

public record DebugUnknownEvent(String sessionId, String runId, String event, Document frame) implements DebugEvent {
}
