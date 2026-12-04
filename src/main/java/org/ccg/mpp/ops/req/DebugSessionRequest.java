package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public abstract class DebugSessionRequest extends OperationRequest {
    private String sessionId;

    protected DebugSessionRequest(OperationType type) {
        super(type, null, null);
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }
}
