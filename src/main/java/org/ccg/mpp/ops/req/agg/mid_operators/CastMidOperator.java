package org.ccg.mpp.ops.req.agg.mid_operators;

public class CastMidOperator extends BaseMidOperator {
    private String field;
    private CastToType toType;
    private String customTypeName;

    public CastMidOperator(String field, CastToType toType) {
        super(MidOperatorType.CAST);
        this.field = field;
        this.toType = toType;
    }

    public CastMidOperator(String field, String customTypeName) {
        super(MidOperatorType.CAST);
        this.field = field;
        this.toType = CastToType.CUSTOM;
        this.customTypeName = customTypeName;
    }

    public String getField() {
        return field;
    }

    public void setField(String field) {
        this.field = field;
    }

    public CastToType getToType() {
        return toType;
    }

    public void setToType(CastToType toType) {
        this.toType = toType;
    }

    public String getCustomTypeName() {
        return customTypeName;
    }

    public void setCustomTypeName(String customTypeName) {
        this.customTypeName = customTypeName;
    }
}
