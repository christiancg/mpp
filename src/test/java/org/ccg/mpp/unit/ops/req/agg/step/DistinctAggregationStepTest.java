package org.ccg.mpp.unit.ops.req.agg.step;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.ccg.mpp.ops.req.agg.AggregationStepType;
import org.ccg.mpp.ops.req.agg.step.DistinctAggregationStep;
import org.junit.jupiter.api.Test;

public class DistinctAggregationStepTest {
    @Test
    public void test_constructor_sets_distinct_type() {
        String fieldName = "testField";
        DistinctAggregationStep step = new DistinctAggregationStep(fieldName);

        assertEquals(AggregationStepType.DISTINCT, step.getType());
    }

    @Test
    public void test_constructor_accepts_null_field_name() {
        DistinctAggregationStep step = new DistinctAggregationStep(null);

        assertNull(step.getField());
        assertEquals(AggregationStepType.DISTINCT, step.getType());
    }

    @Test
    public void test_getters_and_setters() {
        String initialFieldName = "initialField";
        DistinctAggregationStep step = new DistinctAggregationStep(initialFieldName);

        assertEquals(initialFieldName, step.getField());

        String newFieldName = "newField";
        step.setField(newFieldName);
        assertEquals(newFieldName, step.getField());
    }
}
