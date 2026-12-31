package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugExceptionStoppedEvent extends DebugStoppedEvent {
    private final String errorName;
    private final String errorMessage;

    public DebugExceptionStoppedEvent(String sessionId, String runId, Where where, boolean holdsLocks, String errorName,
            String errorMessage) {
        super(sessionId, runId, where, "exception", List.of(), holdsLocks);
        this.errorName = errorName;
        this.errorMessage = errorMessage;
    }

    public String getErrorName() {
        return errorName;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}
