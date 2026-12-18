package org.ccg.mpp.ops.req.agg.operators;

import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;

public class RegexFieldOperator extends FieldOperator {
    private String flags;

    public RegexFieldOperator(String field, JsonBaseElement value, String flags) {
        super(FieldOperatorType.REGEX, field, value);
        this.flags = flags == null ? "" : flags;
    }

    public String getFlags() {
        return flags;
    }

    public void setFlags(String flags) {
        this.flags = flags;
    }
}
