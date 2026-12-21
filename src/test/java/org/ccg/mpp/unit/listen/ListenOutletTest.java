package org.ccg.mpp.unit.listen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.listen.ListenOutlet;
import org.ccg.mpp.listen.ListenProcessorThread;
import org.ccg.mpp.listen.ResultHasher;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ListenOutletTest {
    private static final String DEFINER = "outlet-definer";
    private static final long BYTES = 100;
    private final Configuration configuration = Configuration.getInstance();
    private ListenManager manager;

    @BeforeAll
    static void setUpAll() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDownAll() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void setUp() {
        manager = new ListenManager();
    }

    @AfterEach
    void restore() {
        configuration.override(ConfigKey.MAX_LISTENS, ConfigKey.MAX_LISTENS.defaultValue());
    }

    private static final class Silent implements ListenOutlet {
        @Override
        public boolean offer(UUID listenId, String hash, byte[] results) {
            return true;
        }

        @Override
        public void end(UUID listenId, String reason) {
        }
    }

    private UUID listenThrough(UUID outlet) {
        final var request = new AggregateRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setAggregationSteps(List.of());
        request.setDirtyRead(true);
        assertNull(manager.reserveOutletBytes(BYTES));
        return manager.registerForOutlet(outlet, DEFINER, request, ResultHasher.hash(List.of(), false), BYTES);
    }

    private void runWorkerOver(UUID listenId) throws InterruptedException {
        final var queue = new LinkedBlockingQueue<UUID>();
        queue.add(listenId);
        final var worker = new Thread(new ListenProcessorThread(queue, manager));
        worker.setDaemon(true);
        worker.start();
        final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (manager.retainedBytes() != 0) {
            if (System.nanoTime() > deadline) {
                fail("the worker never released the ended listen");
            }
            Thread.onSpinWait();
        }
        worker.interrupt();
        worker.join(1000);
        assertFalse(worker.isAlive());
    }

    @Test
    public void test_outlet_listens_take_no_listen_slot() {
        configuration.override(ConfigKey.MAX_LISTENS, "1");
        final var outlet = manager.openOutlet(new Silent());
        listenThrough(outlet);

        assertTrue(manager.hasCapacityFor(UUID.randomUUID()));
        assertEquals(0, manager.listensOf(DEFINER));
        assertEquals(BYTES, manager.retainedBytes());
    }

    @Test
    public void test_closing_an_outlet_drops_its_listens_and_gives_back_their_bytes() {
        final var outlet = new Silent();
        final var outletId = manager.openOutlet(outlet);
        final var listenId = listenThrough(outletId);
        assertSame(outlet, manager.outletOf(outletId));

        manager.closeOutlet(outletId);

        assertNull(manager.outletOf(outletId));
        assertNull(manager.getRegistration(listenId));
        assertEquals(0, manager.retainedBytes());
        assertFalse(manager.unregister(listenId));
    }

    @Test
    public void test_an_ended_outlet_listen_released_after_its_outlet_closed_keeps_the_definers_slots()
            throws Exception {
        assertNull(manager.reserve(DEFINER, 0));
        final var outletId = manager.openOutlet(new Silent());
        final var listenId = listenThrough(outletId);
        manager.markDelivered(listenId);
        assertTrue(manager.end(listenId, "gone"));

        manager.closeOutlet(outletId);
        runWorkerOver(listenId);

        assertEquals(1, manager.listensOf(DEFINER));
        assertEquals(0, manager.retainedBytes());
        manager.release(DEFINER, 0);
    }
}
