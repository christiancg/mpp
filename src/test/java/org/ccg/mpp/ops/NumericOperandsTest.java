package org.ccg.mpp.ops;

import static org.ccg.mpp.test.FieldChangeRequests.document;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.agg.mid_operators.MidOperatorType;
import org.ccg.mpp.utils.FieldPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class NumericOperandsTest {
    private static final JsonObject SOURCE = document(
            "{'n':7,'none':null,'text':'7','flag':true,'day':'#datetime(2024-01-01T10:00)','list':[7],'object':{'n':7}}");

    private static Double valueOf(NumericOperands operands, MidOperatorType type, String field) {
        return operands.fieldValue(type, FieldPath.of(field), SOURCE);
    }

    @Test
    public void test_a_number_is_read_at_any_depth() {
        for (final var operands : NumericOperands.values()) {
            assertEquals(7d, valueOf(operands, MidOperatorType.SUM, "n"));
            assertEquals(7d, valueOf(operands, MidOperatorType.MIN, "object.n"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "text", "flag", "day", "list", "object"})
    public void test_another_kind_is_skipped_or_refused(String field) {
        assertNull(valueOf(NumericOperands.SKIPPING, MidOperatorType.SUM, field));
        final var refused = assertThrows(UpdateRefusedException.class,
                () -> valueOf(NumericOperands.STRICT, MidOperatorType.SUM, field));
        assertEquals(field + " is not a number", refused.getMessage());
    }

    @Test
    public void test_a_missing_field_is_zero_only_for_strict_arithmetic() {
        assertNull(valueOf(NumericOperands.SKIPPING, MidOperatorType.SUM, "missing"));
        assertEquals(0d, valueOf(NumericOperands.STRICT, MidOperatorType.SUM, "missing"));
        assertEquals(0d, valueOf(NumericOperands.STRICT, MidOperatorType.ABS, "object.missing"));
        assertNull(valueOf(NumericOperands.STRICT, MidOperatorType.MIN, "missing"));
        assertNull(valueOf(NumericOperands.STRICT, MidOperatorType.MAX, "missing"));
        assertNull(valueOf(NumericOperands.STRICT, MidOperatorType.AVG, "missing"));
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    public void test_a_result_that_is_not_finite_is_null_or_refused(double result) {
        assertTrue(NumericOperands.SKIPPING.resultOf(MidOperatorType.DIVIDE, result).isJsonNull());
        assertThrows(UpdateRefusedException.class,
                () -> NumericOperands.STRICT.resultOf(MidOperatorType.DIVIDE, result));
    }

    @Test
    public void test_no_values_at_all_is_null_or_refused() {
        assertTrue(NumericOperands.SKIPPING.withoutValues(MidOperatorType.MIN).isJsonNull());
        assertThrows(UpdateRefusedException.class, () -> NumericOperands.STRICT.withoutValues(MidOperatorType.MIN));
    }

    @Test
    public void test_a_refusal_names_the_document_and_the_field() {
        final var response = new UpdateRefusedException("n is not a number").forField("p-1", "total").response();

        assertEquals(ErrorCode.UPDATE_NOT_APPLICABLE.getCode(), response.getErrorCode());
        assertEquals(OperationType.SAVE, response.getType());
        assertEquals("The update can't be applied to a matching document: p-1, can't set total: n is not a number",
                response.getMessage());
    }
}
