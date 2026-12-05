package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.ccg.mpp.simplejs.host.RunResources;
import org.junit.jupiter.api.Test;

public class RunResourcesTest {
    @Test
    public void test_closes_every_entry_even_when_one_throws() {
        final var resources = new RunResources();
        final var closed = new AtomicInteger();
        resources.register(closed::incrementAndGet);
        resources.register(() -> {
            throw new IllegalStateException("boom");
        });
        resources.register(closed::incrementAndGet);
        resources.closeAll();
        assertEquals(2, closed.get());
        assertTrue(resources.isClosed());
    }

    @Test
    public void test_a_released_entry_is_not_closed() {
        final var resources = new RunResources();
        final var closed = new AtomicInteger();
        final AutoCloseable entry = closed::incrementAndGet;
        resources.register(entry);
        resources.release(entry);
        resources.closeAll();
        assertEquals(0, closed.get());
    }

    @Test
    public void test_close_all_is_idempotent_and_refuses_late_registrations() {
        final var resources = new RunResources();
        final var closed = new AtomicInteger();
        resources.register(closed::incrementAndGet);
        resources.closeAll();
        resources.closeAll();
        assertEquals(1, closed.get());
        assertFalse(resources.register(closed::incrementAndGet));
        assertEquals(1, closed.get());
    }
}
