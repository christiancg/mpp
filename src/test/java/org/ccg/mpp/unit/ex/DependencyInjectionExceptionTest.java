package org.ccg.mpp.unit.ex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.ccg.mpp.ex.DependencyInjectionException;
import org.junit.jupiter.api.Test;

public class DependencyInjectionExceptionTest {
    @Test
    public void test_exception_with_cause_has_correct_message() {
        Exception cause = new RuntimeException("Some error");

        DependencyInjectionException exception = new DependencyInjectionException(cause);

        assertEquals("The dependency injection failed", exception.getMessage());
        assertEquals(cause, exception.getCause());
    }

    @Test
    public void test_exception_with_null_cause() {
        DependencyInjectionException exception = new DependencyInjectionException(null);

        assertEquals("The dependency injection failed", exception.getMessage());
        assertNull(exception.getCause());
    }
}
