package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DebugScopesRequest extends DebugRunRequest {
    private int frameId;

    public DebugScopesRequest() {
        super(OperationType.DEBUG_SCOPES);
    }

    public int getFrameId() {
        return frameId;
    }

    public void setFrameId(int frameId) {
        this.frameId = frameId;
    }
}
