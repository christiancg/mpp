package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class CancelScriptRunRequest extends OperationRequest {
    private String runId;

    public CancelScriptRunRequest() {
        super(OperationType.CANCEL_SCRIPT_RUN, null, null);
    }

    public String getRunId() {
        return runId;
    }

    public void setRunId(String runId) {
        this.runId = runId;
    }
}
