package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugEventResponse extends OperationResponse {
    public static final String STOPPED = "stopped";
    public static final String CONTINUED = "continued";
    public static final String OUTPUT = "output";
    public static final String ENDED = "ended";
    public static final String RELEASED = "released";

    private final String sessionId;
    private final boolean isEvent;
    private final String event;
    private final String runId;

    public DebugEventResponse(String sessionId, String event, String runId) {
        super(OperationType.DEBUG_ATTACH, OperationStatus.OK, "Debug event");
        this.sessionId = sessionId;
        this.isEvent = true;
        this.event = event;
        this.runId = runId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public boolean isEvent() {
        return isEvent;
    }

    public String getEvent() {
        return event;
    }

    public String getRunId() {
        return runId;
    }
}
