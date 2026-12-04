package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DebugControlRequest extends DebugRunRequest {
    public static final String PAUSE = "PAUSE";

    private String action;

    public DebugControlRequest() {
        super(OperationType.DEBUG_CONTROL);
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }
}
