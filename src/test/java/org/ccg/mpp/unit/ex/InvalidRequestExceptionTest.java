package org.ccg.mpp.unit.ex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.ccg.mpp.ex.InvalidRequestException;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.junit.jupiter.api.Test;

public class InvalidRequestExceptionTest {
    @Test
    public void test_create_with_cause_exception() {
        Exception cause = new RuntimeException("Original error");

        InvalidRequestException exception = new InvalidRequestException(cause);

        assertEquals("The request is not valid", exception.getMessage());
        assertEquals(cause, exception.getCause());
    }

    @Test
    public void test_create_with_null_cause() {
        InvalidRequestException exception = new InvalidRequestException(null);

        assertEquals("The request is not valid", exception.getMessage());
        assertNull(exception.getCause());
        assertNull(exception.getRequestType());
    }

    @Test
    public void test_the_message_is_the_error_code_message_and_the_type_is_kept() {
        final var exception = new InvalidRequestException(OperationType.SAVE, new RuntimeException("bad"));

        assertEquals(ErrorCode.INVALID_REQUEST.getDefaultMessage(), exception.getMessage());
        assertEquals(OperationType.SAVE, exception.getRequestType());
    }
}
