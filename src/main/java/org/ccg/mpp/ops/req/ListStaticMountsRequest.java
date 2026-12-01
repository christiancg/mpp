package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class ListStaticMountsRequest extends OperationRequest {
    public ListStaticMountsRequest() {
        super(OperationType.LIST_STATIC_MOUNTS, null, null);
    }

    public ListStaticMountsRequest(String projectName) {
        super(OperationType.LIST_STATIC_MOUNTS, projectName, null);
    }
}
