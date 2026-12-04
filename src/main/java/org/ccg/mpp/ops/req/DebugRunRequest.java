package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public abstract class DebugRunRequest extends DebugSessionRequest {
    private String runId;

    protected DebugRunRequest(OperationType type) {
        super(type);
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }
}
