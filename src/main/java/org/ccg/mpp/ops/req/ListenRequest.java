package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;

public class ListenRequest extends OperationRequest {
    private List<BaseAggregationStep> pipeline;

    public ListenRequest(String projectName, String collectionName) {
        super(OperationType.LISTEN, projectName, collectionName);
    }

    public List<BaseAggregationStep> getPipeline() {
        return pipeline;
    }

    public void setPipeline(List<BaseAggregationStep> pipeline) {
        this.pipeline = pipeline;
    }
}
