package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class ResolveTriggerRunRequest extends OperationRequest {
    public static final String DECISION_REPLAY = "REPLAY";
    public static final String DECISION_DISCARD = "DISCARD";

    private String triggerRunId;
    private String decision;

    public ResolveTriggerRunRequest() {
        super(OperationType.RESOLVE_TRIGGER_RUN, null, null);
    }

    public String getTriggerRunId() {
        return triggerRunId;
    }

    public void setTriggerRunId(String triggerRunId) {
        this.triggerRunId = triggerRunId;
    }

    public String getDecision() {
        return decision;
    }

    public void setDecision(String decision) {
        this.decision = decision;
    }
}
