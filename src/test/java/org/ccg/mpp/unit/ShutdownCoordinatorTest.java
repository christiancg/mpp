package org.ccg.mpp.unit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.Socket;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.ccg.mpp.ShutdownCoordinator;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.EventProcessorHelper;
import org.ccg.mpp.bckg_ops.ScheduleExecutor;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.DocumentEvent;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.ClusterServer;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.conn.InFlightRequests;
import org.ccg.mpp.conn.SocketServer;
import org.ccg.mpp.conn.WriteStallWatchdog;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.admin.AdminPageEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.http.HttpServer;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRegistry;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.admin.CollectionIncarnation;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resource.ServiceInstances;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

public class ShutdownCoordinatorTest {
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        IocContainer.get(TriggerExecutor.class).stop();
        IocContainer.get(ServiceInstances.class).resume();
        IocContainer.get(LiveStreams.class).resume();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.resetClients();
        TestUtils.releaseAllLocks();
    }

    private static JsonObject document(String id) {
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        return object;
    }

    // A fresh coordinator per test: shutdown() is deliberately one-shot.
    private static ShutdownCoordinator coordinator() {
        return new ShutdownCoordinator();
    }

    @Test
    public void test_shutdown_tolerates_a_server_that_never_served() {
        final var server = new SocketServer(0);

        assertDoesNotThrow(() -> coordinator().shutdown(server, null));
    }

    @Test
    public void test_shutdown_completes_with_a_run_registered() {
        final var registry = IocContainer.get(ScriptRunRegistry.class);
        final var run = registry.register(ScriptRunKind.RUN_SCRIPT, TestGlobals.PROJECT, null, "alice", null);
        try {
            final var start = System.currentTimeMillis();
            assertDoesNotThrow(() -> coordinator().shutdown(null, null));
            assertTrue(System.currentTimeMillis() - start < Configuration.getInstance().getShutdownTimeoutMs() + 5_000L,
                    "shutdown overran its budget with a run registered");
        } finally {
            registry.unregister(run.runId());
        }
    }

    @Test
    public void test_shutdown_is_one_shot() {
        final var coordinator = coordinator();

        assertDoesNotThrow(() -> coordinator.shutdown(null, null));
        assertDoesNotThrow(() -> coordinator.shutdown(null, null));
    }

    @Test
    public void test_rollback_releases_locks_acquired_on_another_thread() throws Exception {
        final var coll = "shutdown_cross_thread";
        IocContainer.get(org.ccg.mpp.ops.OperationProcessor.class)
                .processMessage(new org.ccg.mpp.ops.req.CreateCollectionRequest(TestGlobals.PROJECT, coll));
        final var session = clientTracker.registerTxSession("shutdown-session", "alice", "edge");
        session.submit(() -> {
            TransactionOperationHelper.start(session.clientId());
            final var request = new SaveRequest(TestGlobals.PROJECT, coll);
            request.setDocument(document("cross-thread"));
            request.set_id("cross-thread");
            return TransactionOperationHelper.bufferSave(request,
                    clientTracker.getActiveTransaction(session.clientId()));
        }).get();
        final var held = clientTracker.getActiveTransaction(session.clientId()).getHeldLocks();
        assertFalse(held.isEmpty(), "the buffered write should hold a lock on the session's own thread");

        TransactionOperationHelper.rollbackOpenTransactionsAtShutdown();

        final var locks = IocContainer.get(org.ccg.mpp.concurrency.ResourceLocking.class);
        final var acquired = new java.util.concurrent.atomic.AtomicBoolean();
        final var other = new Thread(() -> {
            try {
                locks.lock(TestGlobals.PROJECT, coll);
                acquired.set(true);
                locks.release(TestGlobals.PROJECT, coll);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        other.start();
        other.join(5000);

        assertTrue(acquired.get(), "a lock taken on another thread must be released by that thread's own rollback");
        clientTracker.removeTxSession("shutdown-session");
    }

    @Test
    public void test_shutdown_rolls_back_an_open_transaction_and_releases_its_lock() {
        final var clientId = clientTracker.registerForwardedClient("alice");
        TransactionOperationHelper.start(clientId);
        final var transaction = clientTracker.getActiveTransaction(clientId);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document("held"));
        request.set_id("held");
        TransactionOperationHelper.bufferSave(request, transaction);
        assertFalse(transaction.getHeldLocks().isEmpty(), "the buffered write should hold a lock");

        TransactionOperationHelper.rollbackOpenTransactionsAtShutdown();

        assertNull(clientTracker.getActiveTransaction(clientId));
        // Proven by a second transaction taking the same lock: a stranded lock would block here.
        final var nextClient = clientTracker.registerForwardedClient("bob");
        TransactionOperationHelper.start(nextClient);
        final var next = clientTracker.getActiveTransaction(nextClient);
        final var secondRequest = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        secondRequest.setDocument(document("after"));
        secondRequest.set_id("after");
        final var response = TransactionOperationHelper.bufferSave(secondRequest, next);
        assertEquals(org.ccg.mpp.ops.OperationStatus.OK, response.getStatus());
        TransactionOperationHelper.rollback(nextClient);
    }

    @Test
    public void test_shutdown_leaves_no_active_transaction_behind() {
        final var clientId = clientTracker.registerForwardedClient("carol");
        TransactionOperationHelper.start(clientId, UUID.randomUUID(), 0);

        coordinator().shutdown(null, null);

        assertNull(clientTracker.getActiveTransaction(clientId));
    }

    @Test
    public void test_shutdown_drains_the_trigger_queue() {
        final var ran = new java.util.concurrent.atomic.AtomicInteger();
        triggerExecutor.start(_ -> ran.incrementAndGet());
        for (var i = 0; i < 10; i++) {
            triggerExecutor
                    .submit(new org.ccg.mpp.bckg_ops.events.TriggerEvent(org.ccg.mpp.bckg_ops.events.EventType.CREATED,
                            TestGlobals.PROJECT, TestGlobals.COLL, "t", "p", false, List.of(), "alice", 0, null));
        }

        coordinator().shutdown(null, null);

        assertEquals(10, ran.get());
        assertEquals(0, triggerExecutor.pending());
    }

    @Test
    public void test_cache_still_answers_after_shutdown() {
        coordinator().shutdown(null, null);

        assertNotNull(IocContainer.get(Cache.class).getUserProjectNames());
    }

    @Test
    public void test_shutdown_stays_inside_its_budget_with_a_retry_pending() throws Exception {
        final var configuration = org.ccg.mpp.config.Configuration.getInstance();
        final var original = configuration.getShutdownTimeoutMs();
        TestUtils.setPrivateField(configuration, "shutdownTimeoutMs", 3_000L);
        final var triggerExecutor = IocContainer.get(org.ccg.mpp.bckg_ops.TriggerExecutor.class);
        triggerExecutor.start(_ -> {
        });
        triggerExecutor.submitAfter(
                new org.ccg.mpp.bckg_ops.events.TriggerEvent(org.ccg.mpp.bckg_ops.events.EventType.CREATED,
                        TestGlobals.PROJECT, TestGlobals.COLL, "t", "p", false, java.util.List.of(), "alice", 0, null),
                60_000L);
        try {
            final var start = System.currentTimeMillis();
            new ShutdownCoordinator().shutdown(null, null);
            final var elapsed = System.currentTimeMillis() - start;

            assertTrue(elapsed < 3_000L,
                    "a retry parked on the backoff scheduler must not hold the shutdown to its full budget, but it"
                            + " took " + elapsed + "ms");
        } finally {
            TestUtils.setPrivateField(configuration, "shutdownTimeoutMs", original);
        }
    }

    @Test
    public void test_the_schedule_ticker_stops_before_the_triggers_drain() throws Exception {
        final var schedules = IocContainer.get(ScheduleExecutor.class);
        schedules.start(_ -> {
        });
        final var tickerRunningAtTriggerDrain = new AtomicBoolean(true);
        final var triggers = mock(TriggerExecutor.class);
        when(triggers.drain(anyLong())).thenAnswer(_ -> {
            tickerRunningAtTriggerDrain
                    .set(TestUtils.getPrivateField(schedules, "scheduler", ScheduledExecutorService.class) != null);
            return true;
        });
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "triggerExecutor", triggers);

        coordinator.shutdown(null, null);

        assertFalse(tickerRunningAtTriggerDrain.get(),
                "a scheduled run firing during the trigger drain would enqueue into a draining executor");
    }

    @Test
    public void test_the_write_stall_watchdog_stops_with_the_other_sweeps() throws Exception {
        final var watchdog = new WriteStallWatchdog();
        watchdog.start();
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "writeStallWatchdog", watchdog);

        coordinator.shutdown(null, null);

        assertFalse(watchdog.isRunning());
    }

    @Test
    public void test_the_trigger_run_sweep_stops_with_the_other_sweeps() throws Exception {
        final var triggers = mock(TriggerExecutor.class);
        when(triggers.drain(anyLong())).thenReturn(true);
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "triggerExecutor", triggers);

        coordinator.shutdown(null, null);

        final var order = inOrder(triggers);
        order.verify(triggers).stopSweep();
        order.verify(triggers).drain(anyLong());
    }

    @Test
    public void test_services_stop_after_triggers_and_schedules_drain_and_before_the_write_ahead_logs_settle()
            throws Exception {
        final var triggers = mock(TriggerExecutor.class);
        when(triggers.drain(anyLong())).thenReturn(true);
        final var schedules = mock(ScheduleExecutor.class);
        final var services = mock(ServiceInstances.class);
        final var background = mock(BackgroundTaskManager.class);
        final var files = mock(FileSystem.class);
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "triggerExecutor", triggers);
        TestUtils.setPrivateField(coordinator, "scheduleExecutor", schedules);
        TestUtils.setPrivateField(coordinator, "serviceInstances", services);
        TestUtils.setPrivateField(coordinator, "backgroundTaskManager", background);
        TestUtils.setPrivateField(coordinator, "fileSystem", files);

        coordinator.shutdown(null, null);

        final var order = inOrder(services, triggers, schedules, background, files);
        order.verify(services).stopIdleSweep();
        order.verify(triggers).drain(anyLong());
        order.verify(schedules).drain(anyLong());
        order.verify(services).stopAll(anyLong());
        order.verify(background).drain(anyLong());
        order.verify(files).checkpointWriteAheadLogs(anyLong());
    }

    @Test
    public void test_live_streams_end_before_the_http_drain_and_their_sweep_stops() throws Exception {
        final var live = mock(LiveStreams.class);
        final var http = mock(HttpServer.class);
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "liveStreams", live);
        TestUtils.setPrivateField(coordinator, "httpServer", http);

        coordinator.shutdown(null, null);

        final var order = inOrder(live, http);
        order.verify(http).stopAccepting();
        order.verify(live).stopAndCloseAll();
        order.verify(http).drain(anyLong());
        verify(live).stopSweep();
    }

    @Test
    public void test_the_drains_wait_for_a_request_still_in_flight() throws Exception {
        final var inFlight = IocContainer.get(InFlightRequests.class);
        final var idleAtTriggerDrain = new AtomicBoolean(false);
        final var triggers = mock(TriggerExecutor.class);
        when(triggers.drain(anyLong())).thenAnswer(_ -> {
            idleAtTriggerDrain.set(inFlight.current() == 0);
            return true;
        });
        inFlight.enter();
        final var leaving = new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            inFlight.exit();
        });
        leaving.start();
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "triggerExecutor", triggers);

        coordinator.shutdown(null, null);
        leaving.join();

        assertTrue(idleAtTriggerDrain.get(),
                "a write still running when the drains start submits its index events into a draining queue");
    }

    @Test
    public void test_peer_writes_are_refused_before_the_drains() throws Exception {
        final var clusterServer = new ClusterServer(0, "127.0.0.1", null);
        final var refusingAtTriggerDrain = new AtomicBoolean(false);
        final var triggers = mock(TriggerExecutor.class);
        when(triggers.drain(anyLong())).thenAnswer(_ -> {
            refusingAtTriggerDrain.set(clusterServer.isRefusingWrites());
            return true;
        });
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "triggerExecutor", triggers);

        coordinator.shutdown(null, clusterServer);

        assertTrue(refusingAtTriggerDrain.get(),
                "a peer write applied during the drains submits its index events into a draining queue");
    }

    private UUID connectionWithAnOpenTransaction(Socket socket, String id) {
        final var clientId = clientTracker.addClient(socket);
        TransactionOperationHelper.start(clientId);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(id));
        request.set_id(id);
        TransactionOperationHelper.bufferSave(request, clientTracker.getActiveTransaction(clientId));
        return clientId;
    }

    @Test
    public void test_shutdown_waits_for_a_signalled_connection_to_release_and_depart() throws Exception {
        final var socket = TestUtils.clientSocket();
        final var closed = new CountDownLatch(1);
        doAnswer(_ -> {
            closed.countDown();
            return null;
        }).when(socket).close();
        final var clientId = new AtomicReference<UUID>();
        final var opened = new CountDownLatch(1);
        final var connection = Thread.ofVirtual().start(() -> {
            clientId.set(connectionWithAnOpenTransaction(socket, "departing"));
            opened.countDown();
            try {
                if (closed.await(10, TimeUnit.SECONDS)) {
                    TransactionOperationHelper.cleanupOnDisconnect(clientId.get());
                    clientTracker.removeById(clientId.get());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(opened.await(10, TimeUnit.SECONDS));
        final var started = System.currentTimeMillis();

        TransactionOperationHelper.rollbackOpenTransactionsAtShutdown();

        connection.join(5000);
        assertNull(clientTracker.getActiveTransaction(clientId.get()));
        assertTrue(System.currentTimeMillis() - started < 2000,
                "the connection's own cleanup released the wait, so shutdown must not sit out its budget");
    }

    @Test
    public void test_shutdown_stops_waiting_for_a_connection_that_never_departs() {
        final var clientId = connectionWithAnOpenTransaction(TestUtils.clientSocket(), "lingering");
        try {
            final var started = System.currentTimeMillis();

            TransactionOperationHelper.rollbackOpenTransactionsAtShutdown();

            assertTrue(System.currentTimeMillis() - started < 5000, "the departure wait is bounded");
            assertNotNull(clientTracker.getActiveTransaction(clientId),
                    "only the connection's own thread may release its locks, so shutdown leaves the transaction");
        } finally {
            TransactionOperationHelper.cleanupOnDisconnect(clientId);
            clientTracker.removeById(clientId);
        }
    }

    @Test
    public void test_checkpoint_stops_at_the_deadline_and_leaves_the_rest_for_replay() throws Exception {
        final var fileSystem = mock(FileSystem.class);
        final var coordinator = coordinator();
        TestUtils.setPrivateField(coordinator, "fileSystem", fileSystem);
        final var budget = Configuration.getInstance().getShutdownTimeoutMs();
        final var start = System.currentTimeMillis();

        coordinator.shutdown(null, null);

        final var end = System.currentTimeMillis();
        final var deadline = ArgumentCaptor.forClass(Long.class);
        verify(fileSystem).checkpointWriteAheadLogs(deadline.capture());
        assertTrue(deadline.getValue() >= start + budget && deadline.getValue() <= end + budget,
                "the checkpoint step gets the shutdown's own deadline, so it stops starting checkpoints at it");
    }

    @Test
    public void test_shutdown_writes_back_the_dirty_page_rows() throws Exception {
        final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document("rowed"));
        entry.setPage(9);
        EventProcessorHelper.processEvent(new DocumentEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL,
                entry, CollectionIncarnation.current(TestGlobals.PROJECT, TestGlobals.COLL)));
        final var pagesCollection = AdminPageEntry.pagesCollectionName(TestGlobals.PROJECT, TestGlobals.COLL);
        final var row = AdminPageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL, 9);
        final var fs = IocContainer.get(FileSystem.class);

        coordinator().shutdown(null, null);

        try (var rows = fs.streamEntries(Globals.ADMIN_PAGES_PROJECT_NAME, pagesCollection)) {
            assertTrue(rows.anyMatch(stored -> stored.get_id().equals(row)), "the row the drain left dirty is on disk");
        }
    }
}
