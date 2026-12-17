package org.ccg.mpp.ops.req;

import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ops.req.agg.mid_operators.BaseMidOperator;

public sealed interface FieldAssignment {
    String fieldName();

    record Literal(String fieldName, JsonBaseElement value) implements FieldAssignment {
    }

    record FromField(String fieldName, String source) implements FieldAssignment {
    }

    record Computed(String fieldName, BaseMidOperator operator) implements FieldAssignment {
    }

    record Ambiguous(String fieldName) implements FieldAssignment {
    }
}
