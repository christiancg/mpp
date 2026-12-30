package org.ccg.mpp.unit.ops.req.agg.step.map;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.OperatorType;
import org.ccg.mpp.ops.req.agg.mid_operators.BaseMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.MidOperatorType;
import org.ccg.mpp.ops.req.agg.step.map.AddFieldMapOperator;
import org.ccg.mpp.ops.req.agg.step.map.MapOperatorType;
import org.junit.jupiter.api.Test;

public class AddFieldMapOperatorTest {
    @Test
    public void test_constructor_creates_instance_with_valid_parameters() {
        String fieldName = "testField";
        BaseOperator condition = new BaseOperator(OperatorType.FIELD);
        BaseMidOperator operator = new BaseMidOperator(MidOperatorType.SUM);

        AddFieldMapOperator addFieldMapOperator = new AddFieldMapOperator(fieldName, condition, operator);

        assertEquals(MapOperatorType.ADD_FIELD, addFieldMapOperator.getType());
        assertEquals(fieldName, addFieldMapOperator.getField());
        assertEquals(condition, addFieldMapOperator.getCondition());
        assertEquals(operator, addFieldMapOperator.getOperator());
    }

    @Test
    public void test_getters_and_setters() {
        String fieldName = "testField";
        BaseOperator condition = new BaseOperator(OperatorType.FIELD);
        BaseMidOperator operator = new BaseMidOperator(MidOperatorType.SUM);

        AddFieldMapOperator addFieldMapOperator = new AddFieldMapOperator(fieldName, condition, operator);

        assertEquals(MapOperatorType.ADD_FIELD, addFieldMapOperator.getType());
        assertEquals(fieldName, addFieldMapOperator.getField());
        assertEquals(condition, addFieldMapOperator.getCondition());
        assertEquals(operator, addFieldMapOperator.getOperator());
    }
}
