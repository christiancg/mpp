package org.ccg.mpp.ops.resp;

public class DebugReleasedEvent extends DebugEventResponse {
    public static final String PAUSE_LIMIT = "pauseLimit";
    public static final String DETACHED = "detached";

    private final String reason;

    public DebugReleasedEvent(String sessionId, String runId, String reason) {
        super(sessionId, RELEASED, runId);
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }
}
