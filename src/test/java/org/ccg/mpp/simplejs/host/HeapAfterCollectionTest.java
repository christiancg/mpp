package org.ccg.mpp.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

public class HeapAfterCollectionTest {
    private static final long MEGABYTE = 1L << 20;
    private static final long CEILING = 100 * MEGABYTE;
    private static final int GARBAGE_BLOCKS = 64;
    private volatile byte[] garbage;

    @AfterEach
    public void switchOff() {
        ScriptHeapGuard.setCeilingPercent(ScriptHeapGuard.OFF);
    }

    @Test
    public void test_young_full_and_cycle_ends_count_as_collections() {
        assertTrue(HeapAfterCollection.countsAsCollection("end of minor GC"));
        assertTrue(HeapAfterCollection.countsAsCollection("end of major GC"));
        assertTrue(HeapAfterCollection.countsAsCollection("end of GC cycle"));
    }

    @Test
    public void test_pauses_inside_a_concurrent_cycle_do_not_count() {
        assertFalse(HeapAfterCollection.countsAsCollection("end of concurrent GC pause"));
        assertFalse(HeapAfterCollection.countsAsCollection("end of GC pause"));
    }

    @Test
    public void test_only_heap_pools_are_summed() {
        final var heapPool = ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP).findFirst().orElseThrow().getName();
        final var usage = new HashMap<String, MemoryUsage>();
        usage.put(heapPool, new MemoryUsage(0, 7 * MEGABYTE, 8 * MEGABYTE, 8 * MEGABYTE));
        usage.put("Metaspace", new MemoryUsage(0, 50 * MEGABYTE, 60 * MEGABYTE, -1));
        assertEquals(7 * MEGABYTE, HeapAfterCollection.heapBytes(usage));
    }

    @Test
    public void test_a_collection_after_switching_the_guard_on_is_recorded() throws InterruptedException {
        ScriptHeapGuard.setCeilingPercent(75);
        ScriptHeapGuard.setCeilingPercent(75);
        final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        do {
            for (var block = 0; block < GARBAGE_BLOCKS; block++) {
                garbage = new byte[(int) MEGABYTE];
            }
            TimeUnit.MILLISECONDS.sleep(1);
        } while (HeapAfterCollection.lastBytes() == HeapAfterCollection.UNKNOWN && System.nanoTime() < deadline);
        final var recorded = HeapAfterCollection.lastBytes();
        assertNotEquals(HeapAfterCollection.UNKNOWN, recorded);
        assertTrue(recorded <= Runtime.getRuntime().maxMemory());
        assertEquals(MEGABYTE, garbage.length);
    }

    @Test
    public void test_garbage_that_a_collection_freed_does_not_refuse_a_script() {
        assertTrue(ScriptHeapGuard.admits(25 * MEGABYTE, 16 * MEGABYTE, CEILING));
        assertTrue(ScriptHeapGuard.admits(84 * MEGABYTE, 16 * MEGABYTE, CEILING));
    }

    @Test
    public void test_a_heap_still_full_after_a_collection_refuses_a_script() {
        assertFalse(ScriptHeapGuard.admits(85 * MEGABYTE, 16 * MEGABYTE, CEILING));
        assertFalse(ScriptHeapGuard.admits(CEILING, 0L, CEILING - 1));
    }

    @Test
    public void test_no_collection_seen_yet_refuses_a_script_over_the_ceiling() {
        assertFalse(ScriptHeapGuard.admits(HeapAfterCollection.UNKNOWN, 0L, CEILING));
    }
}
