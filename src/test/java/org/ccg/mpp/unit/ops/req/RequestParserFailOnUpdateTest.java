package org.ccg.mpp.unit.ops.req;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ex.InvalidRequestException;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class RequestParserFailOnUpdateTest {
    private static final String PREFIX = "{\"type\":\"SAVE\",\"project\":\"shop\",\"collection\":\"orders\"";

    @BeforeAll
    public static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
    }

    private static SaveRequest parse(String rest) {
        return assertInstanceOf(SaveRequest.class, RequestParser.parseRequest(PREFIX + rest + "}"));
    }

    @Test
    public void test_a_save_without_the_flag_does_not_fail_on_update() {
        assertFalse(parse(",\"document\":{\"_id\":\"o-1\"}").isFailOnUpdate());
    }

    @Test
    public void test_the_flag_is_bound_beside_an_object_id() {
        final var request = parse(",\"failOnUpdate\":true,\"document\":{\"_id\":\"o-1\"}");

        assertTrue(request.isFailOnUpdate());
        assertEquals("o-1", request.get_id());
    }

    @Test
    public void test_the_flag_is_bound_beside_a_request_id() {
        final var request = parse(",\"failOnUpdate\":true,\"_id\":\"o-1\",\"document\":{\"a\":1}");

        assertTrue(request.isFailOnUpdate());
        assertEquals("o-1", request.get_id());
    }

    @Test
    public void test_false_is_bound_as_false() {
        assertFalse(parse(",\"failOnUpdate\":false,\"document\":{\"a\":1}").isFailOnUpdate());
    }

    @Test
    public void test_a_flag_that_is_not_a_boolean_is_an_invalid_command() {
        assertThrows(InvalidRequestException.class,
                () -> RequestParser.parseRequest(PREFIX + ",\"failOnUpdate\":\"yes\",\"document\":{\"a\":1}}"));
    }

    private static BulkSaveRequest parseBulk(String rest) {
        return assertInstanceOf(BulkSaveRequest.class,
                RequestParser.parseRequest(PREFIX.replace("SAVE", "BULK_SAVE") + rest + "}"));
    }

    @Test
    public void test_the_flag_is_bound_on_a_bulk_save() {
        assertTrue(parseBulk(",\"failOnUpdate\":true,\"documents\":[{\"_id\":\"o-1\"}]").isFailOnUpdate());
        assertFalse(parseBulk(",\"documents\":[{\"_id\":\"o-1\"}]").isFailOnUpdate());
    }

    @Test
    public void test_a_bulk_flag_that_is_not_a_boolean_is_an_invalid_command() {
        final var thrown = assertThrows(InvalidRequestException.class,
                () -> parseBulk(",\"failOnUpdate\":1,\"documents\":[{\"_id\":\"o-1\"}]"));

        assertEquals(OperationType.BULK_SAVE, thrown.getRequestType());
    }

    @Test
    public void test_a_field_of_the_wrong_type_is_an_invalid_command_on_any_request() {
        assertThrows(InvalidRequestException.class, () -> RequestParser.parseRequest(
                "{\"type\":\"SAVE_PROCEDURE\",\"project\":\"shop\",\"name\":\"total\",\"ifVersion\":\"x\"}"));
    }
}
