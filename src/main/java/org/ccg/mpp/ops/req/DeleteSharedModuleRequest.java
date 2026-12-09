package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DeleteSharedModuleRequest extends OperationRequest {
    private String name;

    public DeleteSharedModuleRequest() {
        super(OperationType.DELETE_SHARED_MODULE, null, null);
    }

    public DeleteSharedModuleRequest(String name) {
        this();
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
