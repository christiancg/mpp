package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;

public class AggregateRequest extends OperationRequest {
    private List<BaseAggregationStep> pipeline;
    private boolean analyze;

    public AggregateRequest(String projectName, String collectionName) {
        super(OperationType.AGGREGATE, projectName, collectionName);
    }

    public List<BaseAggregationStep> getPipeline() {
        return pipeline;
    }

    public void setPipeline(List<BaseAggregationStep> pipeline) {
        this.pipeline = pipeline;
    }

    public boolean isAnalyze() {
        return analyze;
    }

    public void setAnalyze(boolean analyze) {
        this.analyze = analyze;
    }
}
