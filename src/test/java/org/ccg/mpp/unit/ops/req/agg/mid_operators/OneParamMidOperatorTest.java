package org.ccg.mpp.unit.ops.req.agg.mid_operators;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.ops.req.agg.mid_operators.MidOperatorType;
import org.ccg.mpp.ops.req.agg.mid_operators.OneParamMidOperator;
import org.junit.jupiter.api.Test;

public class OneParamMidOperatorTest {
    @Test
    public void test_create_operator_with_valid_params() {
        MidOperatorType type = MidOperatorType.ABS;
        String operand = "field1";

        OneParamMidOperator operator = new OneParamMidOperator(type, operand);

        assertEquals(type, operator.getType());
        assertEquals(operand, operator.getOperand());
    }

    @Test
    public void test_getters_and_setters() {
        MidOperatorType type = MidOperatorType.ABS;
        String operand = "field1";

        OneParamMidOperator operator = new OneParamMidOperator(type, operand);

        assertEquals(type, operator.getType());
        assertEquals(operand, operator.getOperand());

        String newOperand = "field2";
        operator.setOperand(newOperand);
        assertEquals(newOperand, operator.getOperand());
    }
}
