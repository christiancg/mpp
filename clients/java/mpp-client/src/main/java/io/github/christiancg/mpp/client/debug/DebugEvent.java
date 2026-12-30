package io.github.christiancg.mpp.client.debug;

public sealed interface DebugEvent permits DebugStoppedEvent, DebugContinuedEvent, DebugOutputEvent, DebugEndedEvent,
        DebugReleasedEvent, DebugUnknownEvent {
    String sessionId();

    String runId();
}
