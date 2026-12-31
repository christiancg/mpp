package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.io.IOException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.ProcedureDefinition;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.data.admin.AdminTriggerRunEntry;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.TriggerRunIndex;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.ops.TriggerRunRecovery;
import org.ccg.mpp.ops.TwoPhaseParticipant;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.tx.CommittedOpTriggers;
import org.ccg.mpp.ops.tx.TransactionRecovery;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TransactionRecordCalls;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TriggerStartupReplayTest {
    private static final Configuration configuration = Configuration.getInstance();
    private static final String COORDINATOR = "127.0.0.1:9000";

    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final CopyOnWriteArrayList<TriggerEvent> captured = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        IocContainer.get(TriggerExecutor.class).stop();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        triggerExecutor.stop();
        triggerExecutor.start(captured::add);
        TriggerTestSupport.consumeAllPendingRuns();
        captured.clear();
        final var definition = new ProcedureDefinition("noop", "export default 1;", 1L, null, true, 1L, 1L, "admin");
        fs.metadataFiles().writeProcedure(TestGlobals.PROJECT, "noop", eJson.toJson(definition.toJsonObject()));
        cache.putProcedure(TestGlobals.PROJECT, definition);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit",
                        new LinkedHashSet<>(Set.of(EventType.CREATED, EventType.UPDATED)), "noop",
                        TriggerDefinition.MODE_DOCUMENT, false, true, "admin", 1L, 1L, 1L, "admin")));
    }

    private static JsonObject document(String id) {
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        object.add("value", new JsonString("v"));
        return object;
    }

    private static List<String> collections() {
        return List.of(Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    private String crashAfterStagingCommittedSlice(String id, boolean prepared) throws Exception {
        final var clientId = clientTracker.registerForwardedClient("admin");
        TransactionOperationHelper.start(clientId);
        final var transaction = clientTracker.getActiveTransaction(clientId);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(id));
        request.set_id(id);
        TransactionOperationHelper.bufferSave(request, transaction);
        TransactionRecordCalls.persistBufferedOps(transaction);
        final var transactionId = transaction.getTransactionId().toString();
        if (prepared) {
            Tx2pcLog.recordParticipantPrepared(transactionId, COORDINATOR, List.of(COORDINATOR), collections());
        }
        final var ops = AdminOperationHelper.readTransactionOps(transaction.getBufferedOpIds());
        ops.sort(Comparator.comparingLong(AdminTransactionEntry::getSeq));
        final var applier = new org.ccg.mpp.ops.tx.VersionedApply(IocContainer.get(ListenManager.class));
        assertTrue(TransactionRecovery.applyAllWithRetry(ops, transactionId, applier), "the slice's ops must apply");
        CommittedOpTriggers.stage(ops, "admin", 0, transaction, applier.outcomes(), transactionId);
        if (!prepared) {
            AdminOperationHelper.deleteTransactionOps(transaction.getBufferedOpIds());
        }
        clientTracker.removeById(clientId);
        TestUtils.releaseAllLocks();
        return transactionId;
    }

    private Set<String> pendingRunIds() throws Exception {
        final var runIds = new HashSet<String>();
        for (final var entry : TriggerRunLog.pending()) {
            runIds.add(entry.getTriggerRunId());
        }
        return runIds;
    }

    private List<String> queuedRunIds() {
        letTheExecutorSettle();
        return captured.stream().map(TriggerEvent::getTriggerRunId).toList();
    }

    private static void letTheExecutorSettle() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    public void test_run_of_a_prepared_slice_is_left_to_its_replay() throws Exception {
        final var transactionId = crashAfterStagingCommittedSlice("prepared-replayed", true);
        final var staged = pendingRunIds();
        assertFalse(staged.isEmpty(), "the crash must leave the staged run on disk");

        final var startupRuns = TriggerRunRecovery.startupRunIds();
        assertTrue(startupRuns.stream().noneMatch(staged::contains),
                "a run of a still-prepared slice belongs to its replay, not to startup recovery");

        TwoPhaseParticipant.resolveFromDurable(transactionId, true, 0L);
        TriggerRunRecovery.recoverLocal(startupRuns);

        final var queued = queuedRunIds();
        assertEquals(staged.size(), queued.size(), "each staged run must be queued exactly once: " + queued);
        assertEquals(staged, new HashSet<>(queued));
    }

    @Test
    public void test_run_of_an_unresolved_prepared_slice_is_not_run_by_startup_recovery() throws Exception {
        final var transactionId = crashAfterStagingCommittedSlice("prepared-unresolved", true);
        final var staged = pendingRunIds();

        TriggerRunRecovery.recoverLocal(TriggerRunRecovery.startupRunIds());
        assertTrue(queuedRunIds().isEmpty(), "startup recovery must leave an unresolved slice's run to its replay");

        TwoPhaseParticipant.resolveFromDurable(transactionId, true, 0L);
        assertEquals(staged, new HashSet<>(queuedRunIds()), "the replay must queue the run once");
        assertEquals(staged.size(), captured.size());
    }

    @Test
    public void test_run_of_a_finished_local_commit_is_recovered_at_startup() throws Exception {
        crashAfterStagingCommittedSlice("finished-commit", false);
        final var staged = pendingRunIds();
        assertFalse(staged.isEmpty());

        final var startupRuns = TriggerRunRecovery.startupRunIds();
        assertTrue(startupRuns.containsAll(staged), "a run whose transaction holds no marker is recovery's to replay");

        TriggerRunRecovery.recoverLocal(startupRuns);
        assertEquals(staged, new HashSet<>(queuedRunIds()));
        assertEquals(staged.size(), captured.size());
    }

    @Test
    public void test_record_without_transaction_id_is_recovered_as_before() throws Exception {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document("standalone"));
        request.set_id("standalone");
        processor.processMessage(request);
        final var standaloneRuns = pendingRunIds();
        assertFalse(standaloneRuns.isEmpty(), "a standalone save must leave its run pending");
        assertTrue(
                TriggerRunLog.pending().stream().map(AdminTriggerRunEntry::getTransactionId).allMatch(Objects::isNull),
                "a standalone run carries no transaction id");

        assertTrue(TriggerRunRecovery.startupRunIds().containsAll(standaloneRuns));
    }

    @Test
    public void test_staged_transaction_id_is_the_transaction_that_produced_the_run() throws Exception {
        final var transactionId = crashAfterStagingCommittedSlice("stamped", true);

        assertTrue(TriggerRunLog.pending().stream().allMatch(entry -> transactionId.equals(entry.getTransactionId())),
                "every chunk of a deterministic run must name its transaction");
        Tx2pcLog.deleteParticipantMarker(transactionId);
    }

    @Test
    public void test_startup_run_ids_falls_back_to_every_pending_run_when_records_cannot_be_read() throws Exception {
        final var transactionId = crashAfterStagingCommittedSlice("unreadable", true);
        final var everyPending = TriggerRunLog.pendingRunIds();
        for (final var runId : everyPending) {
            TriggerRunLog.recordIdsFor(runId).forEach(TriggerRunIndex::forget);
        }

        try (var ignored = mockStatic(AdminOperationHelper.class, CALLS_REAL_METHODS)) {
            ignored.when(() -> AdminOperationHelper.readTriggerRuns(anyList())).thenThrow(new IOException("torn"));

            assertEquals(everyPending, TriggerRunRecovery.startupRunIds());
        }
        Tx2pcLog.deleteParticipantMarker(transactionId);
    }

    @Test
    public void test_unknown_transaction_id_is_not_fenced() {
        assertFalse(org.ccg.mpp.ops.tx.SliceStateMachine.isFenced(UUID.randomUUID().toString()));
    }
}
