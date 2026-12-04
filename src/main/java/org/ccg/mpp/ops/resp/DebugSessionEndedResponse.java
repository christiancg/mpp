package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;

public class DebugSessionEndedResponse extends OperationResponse {
    private final String sessionId;

    public DebugSessionEndedResponse(String sessionId) {
        super(OperationType.DEBUG_ATTACH, ErrorCode.DEBUG_SESSION_ENDED);
        this.sessionId = sessionId;
    }

    public String getSessionId() {
        return sessionId;
    }
}
