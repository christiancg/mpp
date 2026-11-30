package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DeleteStaticMountRequest extends OperationRequest {
    private String name;

    public DeleteStaticMountRequest() {
        super(OperationType.DELETE_STATIC_MOUNT, null, null);
    }

    public DeleteStaticMountRequest(String projectName, String name) {
        super(OperationType.DELETE_STATIC_MOUNT, projectName, null);
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
