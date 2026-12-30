package org.ccg.mpp.ops.req.agg.step;

import org.ccg.mpp.ops.req.agg.AggregationStepType;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;

public class DistinctAggregationStep extends BaseAggregationStep {
    private String field;

    public DistinctAggregationStep(final String field) {
        super(AggregationStepType.DISTINCT);
        this.field = field;
    }

    public String getField() {
        return field;
    }

    public void setField(String field) {
        this.field = field;
    }
}
