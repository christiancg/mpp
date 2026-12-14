package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DeleteResourceRequest extends OperationRequest {
    private String name;

    public DeleteResourceRequest() {
        super(OperationType.DELETE_RESOURCE, null, null);
    }

    public DeleteResourceRequest(String projectName, String name) {
        super(OperationType.DELETE_RESOURCE, projectName, null);
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
