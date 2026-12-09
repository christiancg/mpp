package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class ListSharedModulesRequest extends OperationRequest {
    private boolean includeSource;

    public ListSharedModulesRequest() {
        super(OperationType.LIST_SHARED_MODULES, null, null);
    }

    public ListSharedModulesRequest(String projectName) {
        super(OperationType.LIST_SHARED_MODULES, projectName, null);
    }

    public boolean isIncludeSource() {
        return includeSource;
    }

    public void setIncludeSource(boolean includeSource) {
        this.includeSource = includeSource;
    }
}
