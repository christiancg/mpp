package org.ccg.mpp.unit.bckg_ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.bckg_ops.events.IndexRepairEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.ScriptRunHistory;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRecord;
import org.ccg.mpp.ops.admin.CollectionIncarnation;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DrainFollowOnEventTest {
    private static final long WAIT_MILLIS = 5_000L;
    private static final long DRAIN_MILLIS = 300L;
    private static final long REPAIR_LOCK_WAIT_MS = 20L;

    private final BackgroundTaskManager backgroundTaskManager = IocContainer.get(BackgroundTaskManager.class);
    private final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final Configuration configuration = Configuration.getInstance();
    private int origThreads;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        origThreads = configuration.getBackgroundProcessingThreads();
        TestUtils.setPrivateField(configuration, "backgroundProcessingThreads", 2);
        TestUtils.setPrivateField(configuration, "scriptRunHistoryEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptRunHistoryKinds", "TRIGGER");
        ScriptRunHistory.reset();
    }

    @AfterEach
    public void tearDown() throws Exception {
        backgroundTaskManager.stopBackgroundWorkers();
        TestUtils.setPrivateField(configuration, "backgroundProcessingThreads", origThreads);
        TestUtils.setPrivateField(configuration, "scriptRunHistoryEnabled", false);
        TestUtils.setPrivateField(configuration, "scriptRunHistoryKinds",
                ConfigKey.SCRIPT_RUN_HISTORY_KINDS.defaultValue());
        ScriptRunHistory.reset();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static ScriptRunRecord row(String runId) {
        return new ScriptRunRecord(runId, ScriptRunKind.TRIGGER, TestGlobals.PROJECT, "audit", "proc", TestGlobals.COLL,
                "CREATED", "admin", "admin", 1L, 2L, 1, ScriptRunRecord.OUTCOME_OK, null, null, null, null, null,
                false);
    }

    private boolean isDraining() throws Exception {
        return TestUtils.getPrivateField(backgroundTaskManager, "draining", Boolean.class);
    }

    private static void awaitTrue(Condition condition) throws Exception {
        final var deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS);
        while (!condition.holds()) {
            assertTrue(System.nanoTime() < deadline, "the condition never became true");
            Thread.onSpinWait();
        }
    }

    private interface Condition {
        boolean holds() throws Exception;
    }

    @Test
    public void test_a_history_row_written_during_the_drain_keeps_its_index_event() throws Exception {
        backgroundTaskManager.startBackgroundWorkers();
        ScriptRunHistory.write(row("warm-up"));
        assertNotNull(cache.getAdminCollectionEntry(TestGlobals.PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME));
        awaitTrue(() -> backgroundTaskManager.pending() == 0);

        locks.lock(TestGlobals.PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME);
        final CompletableFuture<Boolean> drained;
        try {
            ScriptRunHistory.record(row("during-drain"));
            awaitTrue(() -> backgroundTaskManager.pending() == 1);
            drained = CompletableFuture.supplyAsync(() -> backgroundTaskManager.drain(WAIT_MILLIS));
            awaitTrue(this::isDraining);
        } finally {
            locks.release(TestGlobals.PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME);
        }

        assertTrue(drained.get(WAIT_MILLIS * 2, TimeUnit.MILLISECONDS), "the drain must wait for the follow-on event");
        assertEquals(0, backgroundTaskManager.pending());
        assertNotNull(
                cache.getWholeCollection(TestGlobals.PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME).get("during-drain"));
        assertTrue(pendingIndexWrites.idsFor(TestGlobals.PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME).isEmpty(),
                "a rejected index event left the row pending, and the next start reported an unclean stop");
    }

    private int pendingAfterASaveWhileDraining(boolean followOn) throws Exception {
        TestUtils.setPrivateField(backgroundTaskManager, "draining", true);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var document = new JsonObject();
        document.addProperty("name", "row");
        request.setDocument(document);
        request.setBackgroundFollowOn(followOn);
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            assertEquals(OperationStatus.OK, SaveOperationHelper.executeSave(request).getStatus());
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
            TestUtils.setPrivateField(backgroundTaskManager, "draining", false);
        }
        return backgroundTaskManager.pending();
    }

    private int pendingAfterABulkSaveWhileDraining(boolean followOn) throws Exception {
        TestUtils.setPrivateField(backgroundTaskManager, "draining", true);
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var first = new JsonObject();
        first.addProperty("name", "first");
        final var second = new JsonObject();
        second.addProperty("name", "second");
        request.setDocuments(List.of(first, second));
        request.setBackgroundFollowOn(followOn);
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            assertEquals(OperationStatus.OK, SaveOperationHelper.executeBulkSave(request).getStatus());
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
            TestUtils.setPrivateField(backgroundTaskManager, "draining", false);
        }
        return backgroundTaskManager.pending();
    }

    @Test
    public void aFollowOnBulkSaveIsQueuedWhileDraining() throws Exception {
        final var before = backgroundTaskManager.pending();
        assertEquals(before + 1, pendingAfterABulkSaveWhileDraining(true));
    }

    @Test
    public void aClientBulkSaveIsRefusedWhileDraining() throws Exception {
        final var before = backgroundTaskManager.pending();
        assertEquals(before, pendingAfterABulkSaveWhileDraining(false));
    }

    @Test
    public void aFollowOnSaveIsQueuedWhileDraining() throws Exception {
        final var before = backgroundTaskManager.pending();
        assertEquals(before + 1, pendingAfterASaveWhileDraining(true));
    }

    @Test
    public void aClientSaveIsRefusedWhileDraining() throws Exception {
        final var before = backgroundTaskManager.pending();
        assertEquals(before, pendingAfterASaveWhileDraining(false));
    }

    @Test
    public void aRepairPassResubmittingDuringTheDrainIsCutAtTheDrainTimeout() throws Exception {
        final var lockTimeout = configuration.getTransactionLockTimeoutMs();
        TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs", REPAIR_LOCK_WAIT_MS);
        final var entry = cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        final var indexes = new HashSet<>(entry.getIndexes());
        indexes.add("name");
        entry.setIndexes(indexes);
        backgroundTaskManager.startBackgroundWorkers();
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            assertTrue(backgroundTaskManager
                    .submitMaintenance(new IndexRepairEvent(TestGlobals.PROJECT, TestGlobals.COLL, List.of("busy"),
                            CollectionIncarnation.current(TestGlobals.PROJECT, TestGlobals.COLL), 0L)));
            final var started = System.nanoTime();

            assertFalse(backgroundTaskManager.drain(DRAIN_MILLIS), "the repair pass keeps resubmitting itself");

            assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(WAIT_MILLIS),
                    "the drain is bounded by its timeout, whatever the maintenance queue does");
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
            TestUtils.setPrivateField(configuration, "transactionLockTimeoutMs", lockTimeout);
        }
    }
}
