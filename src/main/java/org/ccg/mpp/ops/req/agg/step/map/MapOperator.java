package org.ccg.mpp.ops.req.agg.step.map;

import org.ccg.mpp.ops.req.agg.BaseOperator;

public class MapOperator {
    private final MapOperatorType type;
    private final String field;
    private final BaseOperator condition;

    public MapOperator(MapOperatorType type, String field, BaseOperator condition) {
        this.type = type;
        this.field = field;
        this.condition = condition;
    }

    public MapOperatorType getType() {
        return type;
    }

    public String getField() {
        return field;
    }

    public BaseOperator getCondition() {
        return condition;
    }
}
