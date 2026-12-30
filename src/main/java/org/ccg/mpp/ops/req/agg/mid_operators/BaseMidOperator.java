package org.ccg.mpp.ops.req.agg.mid_operators;

public class BaseMidOperator {
    private final MidOperatorType type;

    public BaseMidOperator(MidOperatorType type) {
        this.type = type;
    }

    public MidOperatorType getType() {
        return type;
    }
}
