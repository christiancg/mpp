package org.ccg.mpp.ops.req;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;

public class ListUsersRequest extends OperationRequest {
    private List<BaseAggregationStep> pipeline;

    public ListUsersRequest() {
        super(OperationType.LIST_USERS, null, null);
        this.pipeline = new ArrayList<>();
    }

    public List<BaseAggregationStep> getPipeline() {
        return pipeline != null ? pipeline : new ArrayList<>();
    }

    public void setPipeline(List<BaseAggregationStep> pipeline) {
        this.pipeline = pipeline;
    }
}
