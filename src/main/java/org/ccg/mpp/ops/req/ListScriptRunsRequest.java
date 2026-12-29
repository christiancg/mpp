package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class ListScriptRunsRequest extends OperationRequest {
    public ListScriptRunsRequest() {
        super(OperationType.LIST_SCRIPT_RUNS, null, null);
    }
}
