package org.ccg.mpp.ops.resp;

public class DebugEndedEvent extends DebugEventResponse {
    private final String outcome;

    public DebugEndedEvent(String sessionId, String runId, String outcome) {
        super(sessionId, ENDED, runId);
        this.outcome = outcome;
    }

    public String getOutcome() {
        return outcome;
    }
}
