package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DebugDetachRequest extends DebugSessionRequest {
    public DebugDetachRequest() {
        super(OperationType.DEBUG_DETACH);
    }
}
