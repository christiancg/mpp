package org.ccg.mpp.ops.req.agg.step.map;

import org.ccg.mpp.ops.req.agg.BaseOperator;

public class RemoveFieldMapOperator extends MapOperator {
    private final transient boolean givenOperator;

    public RemoveFieldMapOperator(String fieldName, BaseOperator condition) {
        this(fieldName, condition, false);
    }

    public RemoveFieldMapOperator(String fieldName, BaseOperator condition, boolean givenOperator) {
        super(MapOperatorType.REMOVE_FIELD, fieldName, condition);
        this.givenOperator = givenOperator;
    }

    public boolean isGivenOperator() {
        return givenOperator;
    }
}
