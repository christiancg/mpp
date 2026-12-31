package org.ccg.mpp.ops.req.agg.step;

import org.ccg.mpp.ops.req.agg.AggregationStepType;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;

public class JoinAggregationStep extends BaseAggregationStep {
    private String joinCollection;
    private String localField;
    private String remoteField;
    private String resultField;

    public JoinAggregationStep(final String joinCollection, final String localField, final String remoteField,
            final String resultField) {
        super(AggregationStepType.JOIN);
        this.joinCollection = joinCollection;
        this.localField = localField;
        this.remoteField = remoteField;
        this.resultField = resultField;
    }

    public String getJoinCollection() {
        return joinCollection;
    }

    public void setJoinCollection(String joinCollection) {
        this.joinCollection = joinCollection;
    }

    public String getLocalField() {
        return localField;
    }

    public void setLocalField(String localField) {
        this.localField = localField;
    }

    public String getRemoteField() {
        return remoteField;
    }

    public void setRemoteField(String remoteField) {
        this.remoteField = remoteField;
    }

    public String getResultField() {
        return resultField;
    }

    public void setResultField(String resultField) {
        this.resultField = resultField;
    }
}
