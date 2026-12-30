package org.ccg.mpp.unit.cluster;

import static org.ccg.mpp.test.Tx2pcFixtures.SELF_ADDRESS;
import static org.ccg.mpp.test.Tx2pcFixtures.collIdentifier;
import static org.ccg.mpp.test.Tx2pcFixtures.findStatus;
import static org.ccg.mpp.test.Tx2pcFixtures.saveOp;
import static org.ccg.mpp.test.Tx2pcFixtures.seedPreparedSlice;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.ccg.mpp.ServerMain;
import org.ccg.mpp.cluster.Tx2pcRecovery;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ex.DurableReplayIncompleteException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.TwoPhaseParticipant;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.TxCommitLog;
import org.ccg.mpp.ops.req.CreateCollectionRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.tx.TransactionRecovery;
import org.ccg.mpp.test.ClusterTestHarness;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.Tx2pcFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DurableReplayIncompleteTest {
    private static final String ABSENT_COLL = "late-collection";
    private final Tx2pcRecovery recovery = IocContainer.get(Tx2pcRecovery.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final ClusterTestHarness cluster = new ClusterTestHarness();
    private final Configuration config = Configuration.getInstance();
    private volatile long origAckTimeoutMs;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        origAckTimeoutMs = config.getReplicationAckTimeoutMs();
        TestUtils.setPrivateField(config, "replicationAckTimeoutMs", 2000L);
        cluster.enableAlone();
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(config, "replicationAckTimeoutMs", origAckTimeoutMs);
        cluster.disable();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static AdminTransactionEntry unappliableOp(String transactionId) {
        return saveOp(transactionId, "client", ABSENT_COLL, "into-a-missing-collection");
    }

    private static String seedUnappliablePreparedSlice() throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        seedPreparedSlice(unappliableOp(transactionId), SELF_ADDRESS, List.of(SELF_ADDRESS));
        return transactionId;
    }

    private void createAbsentCollection() {
        assertEquals(OperationStatus.OK,
                processor.processMessage(new CreateCollectionRequest(TestGlobals.PROJECT, ABSENT_COLL)).getStatus());
    }

    private OperationStatus saveFromAnotherThread() throws Exception {
        final var id = "after-recovery";
        final var status = new AtomicReference<OperationStatus>();
        final var writer = Thread.ofVirtual().start(() -> {
            final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
            request.setDocument(Tx2pcFixtures.document(id));
            request.set_id(id);
            status.set(processor.processMessage(request).getStatus());
        });
        assertTrue(writer.join(java.time.Duration.ofSeconds(10)), "a write from another thread must not park");
        return status.get();
    }

    @Test
    public void test_a_prepared_slice_whose_ops_never_apply_reports_an_incomplete_commit() throws Exception {
        final var transactionId = seedUnappliablePreparedSlice();

        final var thrown = assertThrows(DurableReplayIncompleteException.class,
                () -> TransactionRecovery.resolveFromDurable(transactionId, true, 0L));

        assertTrue(thrown.getMessage().contains(transactionId));
        assertTrue(TxCommitLog.isLocallyCommitted(transactionId), "the decided slice is kept for the next attempt");
        assertFalse(Tx2pcLog.sliceOpIds(transactionId).isEmpty(),
                "the slice's op records are kept for the next attempt");
    }

    @Test
    public void test_a_local_commit_whose_ops_never_apply_reports_an_incomplete_commit() throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        final var unappliable = unappliableOp(transactionId);
        AdminOperationHelper.saveTransactionOp(unappliable);
        TxCommitLog.recordLocalCommit(transactionId, List.of(unappliable.get_id()), List.of(collIdentifier()));

        assertFalse(org.ccg.mpp.ops.tx.TransactionRecovery.finishLocalCommit(transactionId));

        assertTrue(TxCommitLog.isLocallyCommitted(transactionId),
                "the local-commit marker is kept for the next attempt");
    }

    @Test
    public void test_resolving_a_replayable_slice_still_completes_normally() throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        seedPreparedSlice(transactionId, "replayable");

        assertDoesNotThrow(() -> TransactionRecovery.resolveFromDurable(transactionId, true, 0L));

        assertFalse(Tx2pcLog.isPrepared(transactionId));
        assertEquals(OperationStatus.OK, findStatus("replayable"));
    }

    @Test
    public void test_coordinator_recovery_keeps_its_marker_while_its_own_slice_is_incomplete() throws Exception {
        final var transactionId = seedUnappliablePreparedSlice();
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of(SELF_ADDRESS));

        assertDoesNotThrow(recovery::recover);
        assertDoesNotThrow(recovery::recover);

        assertTrue(Tx2pcLog.isCommitted(transactionId),
                "a coordinator whose own slice did not apply must not forget that the transaction committed");
        assertTrue(TxCommitLog.isLocallyCommitted(transactionId),
                "the incomplete slice stays decided rather than aborted");
    }

    @Test
    public void test_an_incomplete_slice_commits_once_its_ops_can_apply_and_frees_its_collection() throws Exception {
        final var transactionId = seedUnappliablePreparedSlice();
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of(SELF_ADDRESS));
        recovery.recover();
        assertTrue(Tx2pcLog.isCommitted(transactionId));

        createAbsentCollection();
        recovery.recover();

        assertFalse(Tx2pcLog.isPrepared(transactionId), "the retried replay finished the slice");
        assertFalse(Tx2pcLog.isCommitted(transactionId), "the coordinator marker goes once every slice committed");
        assertEquals(OperationStatus.OK, findStatus(ABSENT_COLL, "into-a-missing-collection"));
        assertEquals(OperationStatus.OK, saveFromAnotherThread(),
                "every lock hold the failed rounds kept is released once the slice finishes");
    }

    @Test
    public void test_a_replay_that_failed_at_startup_is_finished_by_a_later_round() throws Exception {
        final var transactionId = seedUnappliablePreparedSlice();
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of(SELF_ADDRESS));
        recovery.recoverNow();
        assertTrue(TxCommitLog.isLocallyCommitted(transactionId), "the first round could not apply the slice");

        createAbsentCollection();
        recovery.recoverNow();

        assertFalse(Tx2pcLog.isPrepared(transactionId),
                "a later round finishes the slice the startup round kept locked");
        assertEquals(OperationStatus.OK, findStatus(ABSENT_COLL, "into-a-missing-collection"));
        assertEquals(OperationStatus.OK, saveFromAnotherThread());
    }

    @Test
    public void test_a_half_applied_commit_through_a_live_session_is_not_reported_resolved() throws Exception {
        final var sessionId = "half-applied-session";
        final var session = clientTracker.registerTxSession(sessionId, "tester", "edge-node");
        try {
            session.submit(() -> TransactionOperationHelper.start(session.clientId())).get(10, TimeUnit.SECONDS);
            final var transaction = clientTracker.getActiveTransaction(session.clientId());
            final var transactionId = transaction.getTransactionId().toString();
            transaction.addPendingOp(unappliableOp(transactionId));
            Tx2pcLog.recordParticipantPrepared(transactionId, SELF_ADDRESS, List.of(SELF_ADDRESS),
                    List.of(collIdentifier()), transaction.getPendingOps());
            transaction.markOpsDurable();

            final var thrown = assertThrows(DurableReplayIncompleteException.class,
                    () -> TwoPhaseParticipant.resolveFromDurable(transactionId, true, 5000L));

            assertTrue(thrown.getMessage().contains(transactionId));
            assertTrue(TxCommitLog.isLocallyCommitted(transactionId), "the fenced slice keeps its marker");
            assertNotNull(clientTracker.txSession(sessionId), "the session naming the fenced slice's locks is kept");
        } finally {
            clientTracker.removeTxSession(sessionId);
        }
    }

    @Test
    public void test_a_local_commit_the_startup_cleanup_left_unfinished_is_finished_by_a_recovery_round()
            throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        final var unappliable = unappliableOp(transactionId);
        AdminOperationHelper.saveTransactionOp(unappliable);
        TxCommitLog.recordLocalCommit(transactionId, List.of(unappliable.get_id()), List.of(collIdentifier()));
        final var cleanup = ServerMain.class.getDeclaredMethod("cleanupOrphanedTransactions");
        cleanup.setAccessible(true);
        cleanup.invoke(null);
        assertTrue(TxCommitLog.isLocallyCommitted(transactionId), "the startup finish could not apply the slice");

        createAbsentCollection();
        recovery.recoverNow();

        assertFalse(TxCommitLog.isLocallyCommitted(transactionId),
                "a recovery round finishes the slice, so the startup finish must not have kept its locks on main");
        assertEquals(OperationStatus.OK, saveFromAnotherThread());
    }
}
