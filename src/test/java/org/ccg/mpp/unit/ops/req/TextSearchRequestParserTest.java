package org.ccg.mpp.unit.ops.req;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ex.InvalidCommandException;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.RegexFieldOperator;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.junit.jupiter.api.Test;

public class TextSearchRequestParserTest {
    private static FieldOperator operatorOf(String operatorJson) {
        final var request = (AggregateRequest) RequestParser
                .parseRequest("{\"type\":\"AGGREGATE\",\"projectName\":\"p1\",\"collectionName\":\"c1\","
                        + "\"aggregationSteps\":[{\"type\":\"FILTER\",\"operator\":" + operatorJson + "}]}");
        return (FieldOperator) ((FilterAggregationStep) request.getAggregationSteps().getFirst()).getOperator();
    }

    @Test
    public void test_regex_with_flags() {
        final var operator = assertInstanceOf(RegexFieldOperator.class,
                operatorOf("{\"fieldOperatorType\":\"REGEX\",\"field\":\"name\",\"value\":\"^a\",\"flags\":\"im\"}"));

        assertEquals(FieldOperatorType.REGEX, operator.getFieldOperatorType());
        assertEquals("name", operator.getField());
        assertEquals("^a", operator.getValue().asJsonString().getValue());
        assertEquals("im", operator.getFlags());
    }

    @Test
    public void test_regex_without_flags_has_none() {
        final var operator = assertInstanceOf(RegexFieldOperator.class,
                operatorOf("{\"fieldOperatorType\":\"REGEX\",\"field\":\"name\",\"value\":\"^a\",\"flags\":null}"));

        assertEquals("", operator.getFlags());
    }

    @Test
    public void test_text_defaults_to_all_without_prefix() {
        final var operator = assertInstanceOf(TextFieldOperator.class,
                operatorOf("{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red shoe\"}"));

        assertEquals(TextMatchMode.ALL, operator.getMatch());
        assertFalse(operator.isPrefix());
    }

    @Test
    public void test_text_with_match_and_prefix() {
        final var operator = assertInstanceOf(TextFieldOperator.class, operatorOf(
                "{\"fieldOperatorType\":\"TEXT\",\"field\":\"title\",\"value\":\"red\",\"match\":\"PHRASE\",\"prefix\":true}"));

        assertEquals(TextMatchMode.PHRASE, operator.getMatch());
        assertTrue(operator.isPrefix());
    }

    @Test
    public void test_other_operators_stay_plain() {
        final var operator = operatorOf("{\"fieldOperatorType\":\"CONTAINS\",\"field\":\"name\",\"value\":\"a\"}");

        assertEquals(FieldOperator.class, operator.getClass());
    }

    @Test
    public void test_malformed_options_are_invalid_commands() {
        assertThrows(InvalidCommandException.class, () -> operatorOf(
                "{\"fieldOperatorType\":\"TEXT\",\"field\":\"t\",\"value\":\"a\",\"match\":\"SOME\"}"));
        assertThrows(InvalidCommandException.class, () -> operatorOf(
                "{\"fieldOperatorType\":\"TEXT\",\"field\":\"t\",\"value\":\"a\",\"prefix\":\"yes\"}"));
        assertThrows(InvalidCommandException.class,
                () -> operatorOf("{\"fieldOperatorType\":\"REGEX\",\"field\":\"t\",\"value\":\"a\",\"flags\":1}"));
    }
}
