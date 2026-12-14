package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class ListResourcesRequest extends OperationRequest {
    private List<String> names;
    private boolean includeValues;

    public ListResourcesRequest() {
        super(OperationType.LIST_RESOURCES, null, null);
    }

    public ListResourcesRequest(String projectName) {
        super(OperationType.LIST_RESOURCES, projectName, null);
    }

    public List<String> getNames() {
        return names;
    }

    public void setNames(List<String> names) {
        this.names = names;
    }

    public boolean isIncludeValues() {
        return includeValues;
    }

    public void setIncludeValues(boolean includeValues) {
        this.includeValues = includeValues;
    }
}
