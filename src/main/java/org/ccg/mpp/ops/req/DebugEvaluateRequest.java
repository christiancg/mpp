package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DebugEvaluateRequest extends DebugRunRequest {
    private int frameId;
    private String expression;

    public DebugEvaluateRequest() {
        super(OperationType.DEBUG_EVALUATE);
    }

    public int getFrameId() {
        return frameId;
    }

    public void setFrameId(int frameId) {
        this.frameId = frameId;
    }

    public String getExpression() {
        return expression;
    }

    public void setExpression(String expression) {
        this.expression = expression;
    }
}
