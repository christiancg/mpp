package org.ccg.mpp.unit.ops.req;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.agg.ConjunctionOperatorType;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class RequestParserSaveConditionTest {
    private static final String PREFIX = "{\"type\":\"SAVE\",\"project\":\"shop\",\"collection\":\"orders\"";

    @BeforeAll
    public static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
    }

    private static SaveRequest parse(String rest) {
        return assertInstanceOf(SaveRequest.class, RequestParser.parseRequest(PREFIX + rest + "}"));
    }

    @Test
    public void test_a_field_condition_is_parsed_beside_the_object() {
        final var request = parse(",\"condition\":{\"fieldOperatorType\":\"EQUALS\",\"field\":\"status\","
                + "\"value\":\"pending\"},\"document\":{\"status\":\"expired\"}");

        final var operator = assertInstanceOf(FieldOperator.class, request.getCondition());
        assertEquals(FieldOperatorType.EQUALS, operator.getFieldOperatorType());
        assertEquals("status", operator.getField());
        assertEquals("expired", request.getDocument().get("status").asJsonString().getValue());
        assertNull(request.get_id());
    }

    @Test
    public void test_a_conjunction_condition_is_parsed_recursively() {
        final var request = parse(",\"condition\":{\"conjunctionType\":\"AND\",\"operators\":["
                + "{\"fieldOperatorType\":\"EQUALS\",\"field\":\"status\",\"value\":\"pending\"},"
                + "{\"fieldOperatorType\":\"SMALLER_THAN\",\"field\":\"total\",\"value\":100}]},\"document\":{\"a\":1}");

        final var conjunction = assertInstanceOf(ConjunctionOperator.class, request.getCondition());
        assertEquals(ConjunctionOperatorType.AND, conjunction.getConjunctionType());
        assertEquals(2, conjunction.getOperators().size());
    }

    @Test
    public void test_a_null_condition_is_a_plain_save() {
        final var request = parse(",\"condition\":null,\"document\":{\"_id\":\"o-1\",\"a\":1}");

        assertNull(request.getCondition());
        assertEquals("o-1", request.get_id());
    }

    @Test
    public void test_an_object_id_still_becomes_the_request_id_beside_a_condition() {
        final var request = parse(",\"condition\":{\"fieldOperatorType\":\"EQUALS\",\"field\":\"a\",\"value\":1},"
                + "\"document\":{\"_id\":\"o-1\"}");

        assertEquals("o-1", request.get_id());
    }
}
