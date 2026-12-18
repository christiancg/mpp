package org.ccg.mpp.unit.ops.req.validations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.RegexFieldOperator;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.req.validations.AggregationStepValidator;
import org.ccg.mpp.ops.req.validations.ValidationResult;
import org.junit.jupiter.api.Test;

public class TextSearchValidatorTest {
    private static ValidationResult validate(FieldOperator operator) {
        return AggregationStepValidator.validate(new FilterAggregationStep(operator));
    }

    private static ValidationResult regex(JsonBaseElement value, String flags) {
        return validate(new RegexFieldOperator("name", value, flags));
    }

    private static void assertRefused(ErrorCode expected, ValidationResult result) {
        assertFalse(result.isValid());
        assertEquals(expected, result.getErrorCode(), result.getErrorMessage());
    }

    @Test
    public void test_valid_regex_and_text_pass() {
        assertTrue(regex(new JsonString("^a.*b$"), "ims").isValid());
        assertTrue(validate(new TextFieldOperator("name", new JsonString("red shoe"), null, true)).isValid());
    }

    @Test
    public void test_bad_pattern_flag_and_empty_query_are_400_61() {
        assertRefused(ErrorCode.INVALID_TEXT_SEARCH, regex(new JsonString("("), null));
        assertRefused(ErrorCode.INVALID_TEXT_SEARCH, regex(new JsonString("a"), "g"));
        assertRefused(ErrorCode.INVALID_TEXT_SEARCH,
                validate(new TextFieldOperator("name", new JsonString("!!"), null, false)));
    }

    @Test
    public void test_an_over_long_pattern_is_400_61() {
        final var max = Configuration.getInstance().intValue(ConfigKey.FILTER_MAX_PATTERN_LENGTH);

        assertTrue(regex(new JsonString("a".repeat(max)), null).isValid());
        assertRefused(ErrorCode.INVALID_TEXT_SEARCH, regex(new JsonString("a".repeat(max + 1)), null));
    }

    @Test
    public void test_a_non_string_value_is_a_validation_error() {
        assertRefused(ErrorCode.VALIDATION_ERROR, regex(new JsonNumber(1), null));
        assertRefused(ErrorCode.VALIDATION_ERROR,
                validate(new TextFieldOperator("name", new JsonNumber(1), null, false)));
    }
}
