package io.github.christiancg.mpp.client.debug;

public sealed interface DebugEvent
        permits StoppedEvent, ContinuedEvent, OutputEvent, RunEndedEvent, ReleasedEvent, UnknownEvent {
    String sessionId();

    String runId();
}
