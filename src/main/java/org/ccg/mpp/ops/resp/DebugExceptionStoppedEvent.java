package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugExceptionStoppedEvent extends DebugStoppedEvent {
    private final String exceptionName;
    private final String exceptionMessage;

    public DebugExceptionStoppedEvent(String sessionId, String runId, Where where, boolean holdsLocks,
            String exceptionName, String exceptionMessage) {
        super(sessionId, runId, where, "exception", List.of(), holdsLocks);
        this.exceptionName = exceptionName;
        this.exceptionMessage = exceptionMessage;
    }

    public String getExceptionName() {
        return exceptionName;
    }

    public String getExceptionMessage() {
        return exceptionMessage;
    }
}
