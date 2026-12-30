package org.ccg.mpp.unit.bckg_ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.ccg.mpp.bckg_ops.BackgroundLanes;
import org.ccg.mpp.bckg_ops.BackgroundProcessorThread;
import org.ccg.mpp.bckg_ops.IdleSignal;
import org.ccg.mpp.bckg_ops.events.DocumentEvent;
import org.ccg.mpp.bckg_ops.events.Event;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.unit.ops.index.DueFoldFixture;
import org.junit.jupiter.api.Test;

public class BackgroundProcessorThreadTest {
    private static final long BUSY_WINDOW_MS = 400L;
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final Configuration configuration = Configuration.getInstance();

    @Test
    public void testRunWhenQueueHasEvent() throws InterruptedException {
        final var queue = new BackgroundLanes(1);
        Event mockEvent = new Event(EventType.CREATED) {
        };
        queue.add(mockEvent);

        Thread thread = new Thread(new BackgroundProcessorThread(queue, 0, new AtomicInteger(), new AtomicInteger(),
                new AtomicInteger(), new IdleSignal()));
        thread.start();

        Thread.sleep(1000);
        thread.interrupt();
    }

    @Test
    public void test_a_failed_batch_still_settles_the_count_the_producer_took() throws InterruptedException {
        final var queue = new BackgroundLanes(1);
        final var inFlight = new AtomicInteger(1);
        queue.add(new Event(EventType.CREATED) {
        });

        final var idleSignal = new IdleSignal();
        final var thread = new Thread(new BackgroundProcessorThread(queue, 0, inFlight, new AtomicInteger(),
                new AtomicInteger(1), idleSignal));
        thread.start();
        try {
            assertTrue(idleSignal.awaitIdle(() -> inFlight.get() <= 0, 5000L));
            assertFalse(idleSignal.awaitIdle(() -> inFlight.get() != 0, 100L));
            assertEquals(0, inFlight.get(),
                    "an event counted at submit is settled exactly once, even when its batch throws");
        } finally {
            thread.interrupt();
            thread.join(5000);
        }
    }

    @Test
    public void testRunWhenQueueIsEmpty() {
        final var queue = new BackgroundLanes(1);

        Thread thread = new Thread(new BackgroundProcessorThread(queue, 0, new AtomicInteger(), new AtomicInteger(),
                new AtomicInteger(), new IdleSignal()));
        thread.start();
        assertTrue(thread.isAlive());

        thread.interrupt();
    }

    @Test
    public void test_the_idle_branch_runs_due_index_folds() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        final var worker = new Thread(new BackgroundProcessorThread(new BackgroundLanes(1), 0, new AtomicInteger(),
                new AtomicInteger(), new AtomicInteger(1), new IdleSignal()));
        try {
            new DueFoldFixture().markDue(List.of("tag"));
            worker.start();
            final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (DueFoldFixture.logOf("tag").exists() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }

            assertFalse(DueFoldFixture.logOf("tag").exists(), "an idle worker folds a quiet index's log");
        } finally {
            worker.interrupt();
            worker.join(5000);
            TestUtils.releaseAllLocks();
            TestUtils.standardTearDown();
        }
    }

    private static DbEntry deferredEntry() {
        final var entry = new DbEntry();
        entry.setProjectName(TestGlobals.PROJECT);
        entry.setCollectionName(TestGlobals.COLL);
        entry.set_id("deferred-doc");
        return entry;
    }

    @Test
    public void test_a_deferred_event_stays_counted_until_it_is_processed() throws Exception {
        final var originalTimeout = configuration.getTransactionLockTimeoutMs();
        try {
            TestUtils.standardInitialSetup();
            TestUtils.createTestProjectAndCollection();
            IocContainer.get(Cache.class).getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL)
                    .setIndexes(Set.of("tag"));
            TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs", 20L);
            assertDeferredEventStaysCounted();
        } finally {
            TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs", originalTimeout);
            TestUtils.releaseAllLocks();
            TestUtils.standardTearDown();
        }
    }

    private void assertDeferredEventStaysCounted() throws Exception {
        final var queue = new BackgroundLanes(1);
        final var inFlight = new AtomicInteger(1);
        queue.add(new DocumentEvent(EventType.UPDATED, TestGlobals.PROJECT, TestGlobals.COLL, deferredEntry()));
        final var idleSignal = new IdleSignal();
        final var worker = new Thread(new BackgroundProcessorThread(queue, 0, inFlight, new AtomicInteger(),
                new AtomicInteger(1), idleSignal));

        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            worker.start();
            assertFalse(idleSignal.awaitIdle(() -> inFlight.get() != 1, BUSY_WINDOW_MS),
                    "an event deferred for a busy collection is still pending after every deferral");
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }

        try {
            assertTrue(idleSignal.awaitIdle(() -> inFlight.get() == 0, 5000L),
                    "the deferred event is settled once the collection frees up");
            assertTrue(queue.isEmpty());
        } finally {
            worker.interrupt();
            worker.join(5000);
        }
    }
}
