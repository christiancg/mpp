package org.ccg.mpp.unit.cluster;

import static org.ccg.mpp.test.Tx2pcFixtures.SELF_ADDRESS;
import static org.ccg.mpp.test.Tx2pcFixtures.collIdentifier;
import static org.ccg.mpp.test.Tx2pcFixtures.findStatus;
import static org.ccg.mpp.test.Tx2pcFixtures.saveOp;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.ccg.mpp.cluster.HybridClock;
import org.ccg.mpp.cluster.NodeAddress;
import org.ccg.mpp.cluster.PeerConnectionPool;
import org.ccg.mpp.cluster.Tx2pcDirectory;
import org.ccg.mpp.cluster.Tx2pcRecovery;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.TxCommitLog;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.tx.TransactionRecovery;
import org.ccg.mpp.test.ClusterTestHarness;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.Tx2pcFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class Tx2pcRecoveryTest {
    private static final long LOCK_HOLD_MILLIS = 1_500L;
    private final Configuration config = Configuration.getInstance();
    private final Tx2pcRecovery recovery = IocContainer.get(Tx2pcRecovery.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ClusterTestHarness cluster = new ClusterTestHarness();
    private PeerConnectionPool origPool;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        origPool = TestUtils.getPrivateField(recovery, "pool", PeerConnectionPool.class);
        cluster.enableAlone();
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateField(recovery, "pool", origPool);
        cluster.disable();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void seedPreparedSlice(String transactionId, String id) throws Exception {
        seedPreparedSlice(transactionId, id, SELF_ADDRESS);
    }

    private void seedPreparedSlice(String transactionId, String id, String coordinatorAddress) throws Exception {
        seedPreparedSlice(transactionId, id, coordinatorAddress, List.of(coordinatorAddress));
    }

    private void seedPreparedSlice(String transactionId, String id, String coordinatorAddress,
            List<String> participants) throws Exception {
        final var op = saveOp(transactionId, "client", TestGlobals.COLL, id);
        op.setVersions(List.of(IocContainer.get(HybridClock.class).next()));
        Tx2pcFixtures.seedPreparedSlice(op, coordinatorAddress, participants);
    }

    @Test
    public void test_committed_transaction_is_replayed() throws Exception {
        final var transactionId = "33333333-3333-3333-3333-333333333333";
        seedPreparedSlice(transactionId, "rec-commit");
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of(SELF_ADDRESS));

        recovery.recover();

        assertEquals(OperationStatus.OK, findStatus("rec-commit"));
        assertFalse(Tx2pcLog.isPrepared(transactionId));
        assertFalse(Tx2pcLog.isCommitted(transactionId));
    }

    @Test
    public void test_a_live_undecided_coordinator_leaves_the_slice_in_doubt() throws Exception {
        final var transactionId = "44444444-4444-4444-4444-444444444444";
        seedPreparedSlice(transactionId, "rec-indoubt");
        final var clientTracker = IocContainer.get(ClientTracker.class);
        final var clientId = clientTracker.registerForwardedClient("coordinator");
        clientTracker.setActiveTransaction(clientId, new Transaction(UUID.fromString(transactionId), clientId));
        try {
            recovery.recover();

            assertEquals(OperationStatus.NOT_FOUND, findStatus("rec-indoubt"));
            assertTrue(Tx2pcLog.isPrepared(transactionId),
                    "a coordinator that has not decided must not lose the slice");
            assertEquals(Tx2pcLog.Status.PREPARED, Tx2pcLog.status(transactionId, SELF_ADDRESS));
        } finally {
            clientTracker.clearActiveTransaction(clientId);
            clientTracker.removeById(clientId);
        }
    }

    @Test
    public void test_a_coordinator_that_restarted_before_deciding_presumes_abort() throws Exception {
        final var transactionId = "45454545-4545-4545-4545-454545454545";
        seedPreparedSlice(transactionId, "rec-presumed-abort");
        assertEquals(Tx2pcLog.Status.NO_RECORD, Tx2pcLog.status(transactionId, SELF_ADDRESS));

        recovery.recover();

        assertEquals(OperationStatus.NOT_FOUND, findStatus("rec-presumed-abort"));
        assertFalse(Tx2pcLog.isPrepared(transactionId), "no commit was ever recorded, so the slice is aborted");
    }

    @Test
    public void test_a_prepared_slice_coordinated_elsewhere_still_answers_prepared() throws Exception {
        final var transactionId = "46464646-4646-4646-4646-464646464646";
        seedPreparedSlice(transactionId, "rec-elsewhere", "127.0.0.1:1");

        assertEquals(Tx2pcLog.Status.PREPARED, Tx2pcLog.status(transactionId, SELF_ADDRESS));
        assertEquals(Tx2pcLog.Status.PREPARED, Tx2pcLog.status(transactionId, null));
    }

    @Test
    public void test_committed_transaction_with_mixed_ops_replayed() throws Exception {
        final var seed = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var seedObj = new JsonObject();
        seedObj.add("_id", new JsonString("mix-del"));
        seed.setDocument(seedObj);
        seed.set_id("mix-del");
        processor.processMessage(seed);

        final var transactionId = "77777777-7777-7777-7777-777777777777";
        final var save = new JsonObject();
        save.add("_id", new JsonString("mix-save"));
        AdminOperationHelper.saveTransactionOp(new AdminTransactionEntry(transactionId, "client", 0,
                AdminTransactionEntry.OP_TYPE_SAVE, TestGlobals.PROJECT, TestGlobals.COLL, save));
        final var bulkPayload = new JsonObject();
        final var array = new org.ccg.mpp.ejson.elements.JsonArray();
        final var bulkObj = new JsonObject();
        bulkObj.add("_id", new JsonString("mix-bulk"));
        array.add(bulkObj);
        bulkPayload.add("documents", array);
        AdminOperationHelper.saveTransactionOp(new AdminTransactionEntry(transactionId, "client", 1,
                AdminTransactionEntry.OP_TYPE_BULK_SAVE, TestGlobals.PROJECT, TestGlobals.COLL, bulkPayload));
        final var delPayload = new JsonObject();
        delPayload.add("_id", new JsonString("mix-del"));
        AdminOperationHelper.saveTransactionOp(new AdminTransactionEntry(transactionId, "client", 2,
                AdminTransactionEntry.OP_TYPE_DELETE, TestGlobals.PROJECT, TestGlobals.COLL, delPayload));
        Tx2pcLog.recordParticipantPrepared(transactionId, SELF_ADDRESS, List.of(SELF_ADDRESS),
                List.of(collIdentifier()));
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of(SELF_ADDRESS));

        recovery.recover();

        assertEquals(OperationStatus.OK, findStatus("mix-save"));
        assertEquals(OperationStatus.OK, findStatus("mix-bulk"));
        assertEquals(OperationStatus.NOT_FOUND, findStatus("mix-del"));
    }

    @Test
    public void test_unreachable_coordinator_leaves_in_doubt() throws Exception {
        final var transactionId = "88888888-8888-8888-8888-888888888888";
        seedPreparedSlice(transactionId, "rec-indoubt", "127.0.0.1:1");

        recovery.recover();

        org.junit.jupiter.api.Assertions.assertTrue(Tx2pcLog.isPrepared(transactionId));
        assertEquals(OperationStatus.NOT_FOUND, findStatus("rec-indoubt"));
    }

    @Test
    public void test_coordinator_redrive_to_unreachable_keeps_marker() throws Exception {
        final var transactionId = "99999999-9999-9999-9999-999999999999";
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of("127.0.0.1:1"));

        recovery.recover();

        org.junit.jupiter.api.Assertions.assertTrue(Tx2pcLog.isCommitted(transactionId));
    }

    @Test
    public void test_coordinator_redrive_sends_the_recorded_session_id_not_the_transaction_id() throws Exception {
        final var transactionId = "10101010-1010-1010-1010-101010101010";
        final var sessionId = "20202020-2020-2020-2020-202020202020";
        Tx2pcLog.recordCoordinatorCommit(transactionId, sessionId, List.of("127.0.0.1:2"));
        final var pool = mock(PeerConnectionPool.class);
        final var captor = org.mockito.ArgumentCaptor.forClass(ClusterMessage.class);
        when(pool.request(any(), captor.capture(), anyLong())).thenAnswer(_ -> {
            final var response = new ClusterMessage();
            response.setType(ClusterMessageType.COMMIT_TX_ACK);
            return response;
        });
        TestUtils.setPrivateField(recovery, "pool", pool);

        recovery.recover();

        assertEquals(sessionId, captor.getValue().getTxSessionId(),
                "recovery must re-drive to the session the participant registered under, not the transaction id");
        assertFalse(Tx2pcLog.isCommitted(transactionId));
    }

    @Test
    public void test_a_commit_its_coordinator_is_still_driving_is_not_redriven() throws Exception {
        final var transactionId = "15151515-1515-1515-1515-151515151515";
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of("127.0.0.1:2"));
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenAnswer(_ -> {
            final var response = new ClusterMessage();
            response.setType(ClusterMessageType.COMMIT_TX_ACK);
            return response;
        });
        TestUtils.setPrivateField(recovery, "pool", pool);

        recovery.commitDriving(transactionId);
        try {
            recovery.recover();
        } finally {
            recovery.commitDriven(transactionId);
        }

        verify(pool, never()).request(any(), any(), anyLong());
        assertTrue(Tx2pcLog.isCommitted(transactionId), "the live commit owns its marker until it returns");
        recovery.recover();
        assertFalse(Tx2pcLog.isCommitted(transactionId),
                "once the live commit returned, recovery re-drives what it left");
    }

    @Test
    public void test_a_slice_halted_between_its_decided_and_prepared_markers_is_not_left_in_doubt() throws Exception {
        final var transactionId = "16161616-1616-1616-1616-161616161616";
        seedPreparedSlice(transactionId, "rec-both-markers", "127.0.0.1:1", List.of("127.0.0.1:1", SELF_ADDRESS));
        TxCommitLog.recordLocalCommit(transactionId, Tx2pcLog.sliceOpIds(transactionId), List.of(collIdentifier()));

        assertTrue(TransactionRecovery.finishLocalCommit(transactionId));

        assertEquals(OperationStatus.OK, findStatus("rec-both-markers"));
        assertFalse(TxCommitLog.isLocallyCommitted(transactionId));
        assertFalse(Tx2pcLog.isPrepared(transactionId),
                "a finished slice that keeps its prepared marker is listed in doubt forever, and once its outcome is"
                        + " garbage collected recovery aborts a transaction that committed");
        assertTrue(IocContainer.get(Tx2pcDirectory.class).localInDoubt().stream()
                .noneMatch(tx -> tx.getTransactionId().equals(transactionId)));
    }

    @Test
    public void test_recover_is_noop_when_clustering_disabled() throws Exception {
        TestUtils.setPrivateField(config, "clusterEnabled", false);
        final var transactionId = "55555555-5555-5555-5555-555555555555";
        seedPreparedSlice(transactionId, "rec-noop");
        recovery.recover();
        assertTrue(Tx2pcLog.isPrepared(transactionId));
    }

    private void injectCooperativePool(Tx2pcLog.Status peerStatus) throws Exception {
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenAnswer(invocation -> {
            final NodeAddress address = invocation.getArgument(0);
            if (address.getPort() == 1) {
                throw new java.io.IOException("coordinator unreachable");
            }
            final var response = new ClusterMessage();
            response.setType(ClusterMessageType.TX_STATUS_ACK);
            response.setTxStatus(peerStatus.name());
            return response;
        });
        TestUtils.setPrivateField(recovery, "pool", pool);
    }

    private void injectCoordinatorPool(Tx2pcLog.Status coordinatorStatus) throws Exception {
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenAnswer(_ -> {
            final var response = new ClusterMessage();
            response.setType(ClusterMessageType.TX_STATUS_ACK);
            response.setTxStatus(coordinatorStatus.name());
            return response;
        });
        TestUtils.setPrivateField(recovery, "pool", pool);
    }

    @Test
    public void test_a_restarted_coordinator_with_no_record_is_presumed_abort() throws Exception {
        injectCoordinatorPool(Tx2pcLog.Status.NO_RECORD);
        final var transactionId = seedCrossNodePrepared("no-record");

        recovery.recover();

        assertEquals(OperationStatus.NOT_FOUND, findStatus("no-record"));
        assertFalse(Tx2pcLog.isPrepared(transactionId));
    }

    @Test
    public void test_a_reachable_coordinator_with_a_live_session_leaves_the_slice_in_doubt() throws Exception {
        injectCoordinatorPool(Tx2pcLog.Status.UNKNOWN);
        final var transactionId = seedCrossNodePrepared("live-session");

        recovery.recover();

        assertEquals(OperationStatus.NOT_FOUND, findStatus("live-session"));
        assertTrue(Tx2pcLog.isPrepared(transactionId), "a coordinator still fanning out must not be read as an abort");
    }

    private String seedCrossNodePrepared(String id) throws Exception {
        final var transactionId = java.util.UUID.randomUUID().toString();
        seedPreparedSlice(transactionId, id, "127.0.0.1:1", List.of("127.0.0.1:1", "127.0.0.1:2"));
        return transactionId;
    }

    @Test
    public void test_cooperative_termination_commits_when_peer_committed() throws Exception {
        injectCooperativePool(Tx2pcLog.Status.COMMITTED);
        final var transactionId = seedCrossNodePrepared("coop-commit");
        recovery.recover();
        assertEquals(OperationStatus.OK, findStatus("coop-commit"));
        assertFalse(Tx2pcLog.isPrepared(transactionId));
    }

    @Test
    public void test_cooperative_termination_aborts_when_peer_aborted() throws Exception {
        injectCooperativePool(Tx2pcLog.Status.ABORTED);
        final var transactionId = seedCrossNodePrepared("coop-abort");
        recovery.recover();
        assertEquals(OperationStatus.NOT_FOUND, findStatus("coop-abort"));
        assertFalse(Tx2pcLog.isPrepared(transactionId));
    }

    @Test
    public void test_cooperative_termination_stays_in_doubt_when_peer_prepared() throws Exception {
        injectCooperativePool(Tx2pcLog.Status.PREPARED);
        final var transactionId = seedCrossNodePrepared("coop-indoubt");
        recovery.recover();
        assertEquals(OperationStatus.NOT_FOUND, findStatus("coop-indoubt"));
        assertTrue(Tx2pcLog.isPrepared(transactionId));
    }

    @Test
    public void test_start_runs_periodic_sweep_and_warns() throws Exception {
        final var origInterval = config.getAntiEntropyIntervalMs();
        final var origDead = config.getDeadTimeoutMs();
        final var pool = mock(PeerConnectionPool.class);
        when(pool.request(any(), any(), anyLong())).thenThrow(new java.io.IOException("unreachable"));
        TestUtils.setPrivateField(recovery, "pool", pool);
        seedPreparedSlice("dtx-sweep", "sweep-doc", "127.0.0.1:1");
        TestUtils.setPrivateField(config, "antiEntropyIntervalMs", 50L);
        TestUtils.setPrivateField(config, "deadTimeoutMs", -1L);
        try {
            recovery.start();
            verify(pool, timeout(3000).atLeastOnce()).request(any(), any(), anyLong());
        } finally {
            recovery.stop();
            TestUtils.setPrivateField(config, "antiEntropyIntervalMs", origInterval);
            TestUtils.setPrivateField(config, "deadTimeoutMs", origDead);
        }
    }

    @Test
    public void test_start_is_noop_when_disabled() throws Exception {
        TestUtils.setPrivateField(config, "clusterEnabled", false);
        recovery.start();
        recovery.stop();
    }

    private static Thread collectionLockHolder(CountDownLatch held) {
        return new Thread(() -> {
            final var locks = IocContainer.get(ResourceLocking.class);
            try {
                locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
                held.countDown();
                Thread.sleep(LOCK_HOLD_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
            }
        }, "lock-holder");
    }

    @Test
    @SuppressWarnings("BusyWait")
    public void test_recovery_does_not_run_on_the_membership_thread() throws Exception {
        final var transactionId = "12121212-1212-1212-1212-121212121212";
        seedPreparedSlice(transactionId, "rec-async");
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of(SELF_ADDRESS));
        final var listener = new Tx2pcRecovery();
        final var held = new CountDownLatch(1);
        final var holder = collectionLockHolder(held);
        holder.start();
        assertTrue(held.await(5, java.util.concurrent.TimeUnit.SECONDS));

        final var start = System.nanoTime();
        listener.onMembershipChanged(membershipService.membershipView());
        final var elapsedMillis = (System.nanoTime() - start) / 1_000_000L;

        assertTrue(elapsedMillis < 500L,
                "recovery waits on collection write locks with no timeout, so running it inline stalls the gossip"
                        + " thread and the node is marked dead while it is alive holding locks");
        holder.join(10_000L);
        for (var i = 0; i < 200 && findStatus("rec-async") != OperationStatus.OK; i++) {
            Thread.sleep(20);
        }
        assertEquals(OperationStatus.OK, findStatus("rec-async"),
                "the recovery still runs, just off the gossip thread");
        listener.stop();
    }

    private void savePostRestart(String id) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        object.add("source", new JsonString("post-restart"));
        request.setDocument(object);
        request.set_id(id);
        processor.processMessage(request);
    }

    private String sourceOf() {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("rec-newer");
        final var response = processor.processMessage(request);
        if (response instanceof org.ccg.mpp.ops.resp.FindByIdResponse found && found.getDocument().has("source")) {
            return found.getDocument().get("source").asJsonString().getValue();
        }
        return null;
    }

    @Test
    public void test_in_doubt_slice_does_not_clobber_post_restart_writes() throws Exception {
        final var transactionId = "14141414-1414-1414-1414-141414141414";
        savePostRestart("clock-warmup");
        seedPreparedSlice(transactionId, "rec-newer");
        savePostRestart("rec-newer");
        Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.of(SELF_ADDRESS));

        recovery.recover();

        assertEquals("post-restart", sourceOf(),
                "the node does not hold its prepared slice's locks across a restart, so a replay that overwrites a"
                        + " newer committed version silently loses everything written since the crash");
    }
}
