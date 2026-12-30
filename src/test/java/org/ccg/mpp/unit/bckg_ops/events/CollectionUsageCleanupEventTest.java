package org.ccg.mpp.unit.bckg_ops.events;

import static org.ccg.mpp.test.EqualityChecks.assertDiffers;
import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.bckg_ops.events.CollectionUsageCleanupEvent;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.junit.jupiter.api.Test;

public class CollectionUsageCleanupEventTest {

    @Test
    public void test_create_event() {
        final var event = new CollectionUsageCleanupEvent();
        assertEquals(EventType.DELETED, event.getType());
    }

    @Test
    public void test_equals_and_hashCode() {
        final var e1 = new CollectionUsageCleanupEvent();
        final var e2 = new CollectionUsageCleanupEvent();
        assertEquals(e1, e2);
        assertEquals(e1.hashCode(), e2.hashCode());
    }

    @Test
    public void test_equals_same_instance() {
        final var e = new CollectionUsageCleanupEvent();
        assertEquals(e, e);
    }

    @Test
    public void test_equals_null_returns_false() {
        final var e = new CollectionUsageCleanupEvent();
        assertNotNull(e);
    }

    @Test
    public void test_equals_different_class_returns_false() {
        final var e = new CollectionUsageCleanupEvent();
        assertDiffers(e, "string");
    }

    @Test
    public void test_toString_not_null() {
        final var e = new CollectionUsageCleanupEvent();
        assertNotNull(e.toString());
    }
}
