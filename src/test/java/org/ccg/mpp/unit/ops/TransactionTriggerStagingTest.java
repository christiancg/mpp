package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminTriggerRunEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.TriggerDispatcher;
import org.ccg.mpp.ops.TriggerHelper;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.ops.WriteEffects;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TransactionRecordCalls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;

public class TransactionTriggerStagingTest {
    private static final String CLEAR_LOCAL_COMMIT = "clearLocalCommit";
    private static final String TRIGGER = "t";
    private static final String DOC_ID = "tx-doc";
    private static final String OTHER_COLL = "other-staging";
    private static final String TRANSACTION_ID = "staging-tx";
    private static final Configuration configuration = Configuration.getInstance();

    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final Cache cache = IocContainer.get(Cache.class);

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition(TRIGGER, new LinkedHashSet<>(Set.of(EventType.CREATED)), "recalc",
                        TriggerDefinition.MODE_DOCUMENT, false, true, "owner", 1L, 1L, 1L, "owner")));
        for (final var run : TriggerRunLog.pending()) {
            TriggerDispatcher.consumeQuietly(run.getTriggerRunId(), run.getTriggerName());
        }
    }

    @AfterEach
    public void tearDown() throws Exception {
        cache.removeTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private UUID transactionSavingOneDocument() {
        final var clientId = clientTracker.registerForwardedClient("staging-" + UUID.randomUUID());
        TestUtils.ensureAdminUser(clientTracker.getAuthenticatedUsername(clientId));
        TransactionOperationHelper.start(clientId);
        final var object = new JsonObject();
        object.addProperty("_id", DOC_ID);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(object);
        request.set_id(DOC_ID);
        assertEquals(OperationStatus.OK, TransactionOperationHelper
                .bufferSave(request, clientTracker.getActiveTransaction(clientId)).getStatus());
        return clientId;
    }

    private String transactionIdOf(UUID clientId) {
        return clientTracker.getActiveTransaction(clientId).getTransactionId().toString();
    }

    private static Answer<Object> recordingInto(List<String> calls) {
        return invocation -> {
            calls.add(invocation.getMethod().getName());
            return invocation.callRealMethod();
        };
    }

    private static List<String> recordIdsOfTheRun(String transactionId) {
        return TriggerRunLog.recordIdsFor(TriggerRunLog.deterministicRunId(transactionId, TestGlobals.PROJECT,
                TestGlobals.COLL, TRIGGER, EventType.CREATED, DOC_ID));
    }

    @Test
    public void test_trigger_runs_are_recorded_before_the_commit_marker_is_cleared() {
        final var clientId = transactionSavingOneDocument();
        final var transactionId = transactionIdOf(clientId);
        final var calls = new CopyOnWriteArrayList<String>();

        try (var ignoredAdmin = mockStatic(AdminOperationHelper.class, invocation -> {
            calls.add(TransactionRecordCalls.clearsLocalCommit(invocation, transactionId)
                    ? CLEAR_LOCAL_COMMIT
                    : invocation.getMethod().getName());
            return invocation.callRealMethod();
        }); var ignoredRunLog = mockStatic(TriggerRunLog.class, recordingInto(calls))) {
            assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());
        }

        final var recorded = calls.indexOf("saveTriggerRuns");
        assertTrue(recorded >= 0, "the commit recorded no trigger run: " + calls);
        assertTrue(recorded < calls.indexOf(CLEAR_LOCAL_COMMIT),
                "the run must be durable before the evidence that would replay the commit is gone: " + calls);
    }

    @Test
    public void test_a_committed_transaction_records_its_run_under_the_deterministic_id() {
        final var clientId = transactionSavingOneDocument();
        final var transactionId = transactionIdOf(clientId);

        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());

        assertEquals(1, recordIdsOfTheRun(transactionId).size());
    }

    @Test
    public void test_replay_after_a_kill_past_staging_records_each_run_once() throws Exception {
        final var clientId = transactionSavingOneDocument();
        final var transactionId = transactionIdOf(clientId);
        final var failuresLeft = new AtomicInteger(1);

        try (var ignored = mockStatic(AdminOperationHelper.class, invocation -> {
            if (TransactionRecordCalls.clearsLocalCommit(invocation, transactionId)
                    && failuresLeft.getAndDecrement() > 0) {
                throw new IOException("killed after staging");
            }
            return invocation.callRealMethod();
        })) {
            assertEquals(ErrorCode.TRANSACTION_HALF_APPLIED.getCode(),
                    TransactionOperationHelper.commit(clientId).getErrorCode());
        }
        assertEquals(1, recordIdsOfTheRun(transactionId).size(), "the interrupted commit had already staged its run");

        TransactionOperationHelper.cleanupOrphansAtStartup();

        assertEquals(1, recordIdsOfTheRun(transactionId).size(), "the replay must replace the staged run, not add one");
        assertEquals(1, TriggerRunLog.pending().size());
    }

    @Test
    public void test_same_named_triggers_in_two_collections_keep_separate_records() throws Exception {
        cache.putTriggers(TestGlobals.PROJECT, OTHER_COLL,
                List.of(triggerOn(EventType.CREATED, TriggerDefinition.MODE_DOCUMENT)));
        try {
            final var batch = WriteEffects.batched();
            TriggerHelper.stageCommitted(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                    List.of(entryOf(TestGlobals.COLL, DOC_ID)), "owner", 0, TRANSACTION_ID, batch);
            TriggerHelper.stageCommitted(TestGlobals.PROJECT, OTHER_COLL, EventType.CREATED,
                    List.of(entryOf(OTHER_COLL, DOC_ID)), "owner", 0, TRANSACTION_ID, batch);
            batch.flushStaging(TRANSACTION_ID);

            final var runs = TriggerRunLog.pending();
            assertEquals(2, runs.size(), "each collection's run must keep its own record");
            assertEquals(Set.of(TestGlobals.COLL, OTHER_COLL),
                    runs.stream().map(AdminTriggerRunEntry::getCollName).collect(Collectors.toSet()));
        } finally {
            cache.removeTriggers(TestGlobals.PROJECT, OTHER_COLL);
        }
    }

    @Test
    public void test_batch_deleted_trigger_records_one_run_for_all_deletes() throws Exception {
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(triggerOn(EventType.DELETED, TriggerDefinition.MODE_BATCH)));

        final var batch = WriteEffects.batched();
        TriggerHelper.stageCommitted(
                TestGlobals.PROJECT, TestGlobals.COLL, EventType.DELETED, List.of(entryOf(TestGlobals.COLL, "d1"),
                        entryOf(TestGlobals.COLL, "d2"), entryOf(TestGlobals.COLL, "d3")),
                "owner", 0, TRANSACTION_ID, batch);
        batch.flushStaging(TRANSACTION_ID);

        final var runs = TriggerRunLog.pending();
        assertEquals(1, runs.size());
        assertEquals(3, runs.getFirst().getDocuments().size());
    }

    private static TriggerDefinition triggerOn(EventType type, String mode) {
        return new TriggerDefinition(TRIGGER, new LinkedHashSet<>(Set.of(type)), "recalc", mode, false, true, "owner",
                1L, 1L, 1L, "owner");
    }

    private static DbEntry entryOf(String collName, String id) {
        final var object = new JsonObject();
        object.addProperty("_id", id);
        return DbEntry.fromJsonObject(TestGlobals.PROJECT, collName, object);
    }
}
