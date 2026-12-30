package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ex.DurableReplayIncompleteException;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.TxCommitLog;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.tx.TransactionRecovery;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TransactionRecordCalls;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TransactionCrashAtomicityTest {
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void freshCollection() throws Exception {
        TestUtils.createTestProjectAndCollection();
    }

    private static JsonObject document(String id) {
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        object.add("value", new JsonString("v"));
        return object;
    }

    // Buffers a slice without committing it, exactly as a client transaction would have on disk when the
    // process died: the ops are durable and the marker says the commit had been decided.
    private Transaction bufferSlice(String... ids) throws Exception {
        final var transaction = bufferInMemory(ids);
        TransactionRecordCalls.persistBufferedOps(transaction);
        return transaction;
    }

    private static Transaction bufferInMemory(String... ids) {
        final var transaction = new Transaction(UUID.randomUUID(), UUID.randomUUID());
        for (final var id : ids) {
            final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
            request.setDocument(document(id));
            request.set_id(id);
            TransactionOperationHelper.bufferSave(request, transaction);
        }
        return transaction;
    }

    @Test
    public void test_buffered_ops_are_not_on_disk_before_commit() throws Exception {
        final var transaction = bufferInMemory("in-memory-a", "in-memory-b");
        final var transactionId = transaction.getTransactionId().toString();

        assertEquals(2, transaction.getPendingOps().size());
        assertTrue(transaction.getBufferedOpIds().stream().noneMatch(cache.getTransactionPkIndexes()::containsKey),
                "a buffered op reaches admin/transactions only with the record that decides or prepares it");
        assertTrue(fs.readWholePkIndexFile(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_TRANSACTIONS_COLLECTION_NAME)
                .stream().noneMatch(row -> row.getValue().startsWith(transactionId)));
        TestUtils.releaseAllLocks();
        TransactionOperationHelper.cleanupOrphansAtStartup();
        assertFalse(documentExists("in-memory-a"), "a crash before the commit leaves nothing to replay");
    }

    private boolean documentExists(String id) throws Exception {
        return !cache.getEntriesByIds(TestGlobals.PROJECT, TestGlobals.COLL, java.util.Set.of(id)).isEmpty();
    }

    @Test
    public void test_an_unfinishable_commit_fences_its_collections() throws Exception {
        final var clientTracker = IocContainer.get(org.ccg.mpp.conn.ClientTracker.class);
        final var clientId = clientTracker.registerForwardedClient("fencer");
        TestUtils.ensureAdminUser(clientTracker.getAuthenticatedUsername(clientId));
        TransactionOperationHelper.start(clientId);
        final var transaction = clientTracker.getActiveTransaction(clientId);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document("fenced"));
        request.set_id("fenced");
        TransactionOperationHelper.bufferSave(request, transaction);
        final var corrupt = new org.ccg.mpp.data.admin.AdminTransactionEntry(transaction.getTransactionId().toString(),
                "client", 99, org.ccg.mpp.data.admin.AdminTransactionEntry.OP_TYPE_SAVE, TestGlobals.PROJECT,
                TestGlobals.COLL, new JsonObject());
        transaction.addPendingOp(corrupt);

        final var response = TransactionOperationHelper.commit(clientId);

        assertEquals("500-33", response.getErrorCode(),
                "an unfinishable commit must surface its own code, not a generic transaction error");
        assertNotNull(clientTracker.getActiveTransaction(clientId),
                "the transaction stays registered so its collections stay fenced rather than serving a half-state");
        assertTrue(TxCommitLog.isLocallyCommitted(transaction.getTransactionId().toString()),
                "the commit log must survive so restart recovery can finish the slice");

        TransactionOperationHelper.abortInPlace(clientId);
        assertTrue(TxCommitLog.isLocallyCommitted(transaction.getTransactionId().toString()),
                "teardown must not discard the slice the fence is holding for recovery");

        TxCommitLog.clearLocalCommit(transaction.getTransactionId().toString());
        TransactionOperationHelper.abortInPlace(clientId);
    }

    @Test
    public void test_partially_applied_commit_is_finished_at_startup() throws Exception {
        final var transaction = bufferSlice("a", "b", "c");
        final var transactionId = transaction.getTransactionId().toString();
        TxCommitLog.recordLocalCommit(transactionId, transaction.getBufferedOpIds(),
                List.of(Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL)));
        // Simulates the crash: the first op landed, the rest did not.
        assertTrue(TransactionRecovery.finishLocalCommit(transactionId));

        assertTrue(documentExists("a"));
        assertTrue(documentExists("b"));
        assertTrue(documentExists("c"));
        assertFalse(TxCommitLog.isLocallyCommitted(transactionId));
    }

    @Test
    public void test_startup_sweep_finishes_a_marked_commit_and_discards_an_unmarked_one() throws Exception {
        final var decided = bufferSlice("decided");
        TxCommitLog.recordLocalCommit(decided.getTransactionId().toString(), decided.getBufferedOpIds(),
                List.of(Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL)));
        final var undecided = bufferSlice("undecided");
        TestUtils.releaseAllLocks();

        TransactionOperationHelper.cleanupOrphansAtStartup();

        assertTrue(documentExists("decided"), "a decided commit must be finished, not discarded");
        assertFalse(documentExists("undecided"), "a transaction still buffering must be discarded as before");
        assertTrue(cache.getTransactionPkIndexes().isEmpty(), "no slice or marker may survive the sweep");
        assertNotNull(undecided);
    }

    @Test
    public void test_replay_is_idempotent_for_already_applied_ops() throws Exception {
        final var transaction = bufferSlice("dup");
        final var transactionId = transaction.getTransactionId().toString();
        final var opIds = List.copyOf(transaction.getBufferedOpIds());
        TxCommitLog.recordLocalCommit(transactionId, opIds,
                List.of(Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL)));
        final var ops = AdminOperationHelper.readTransactionOps(opIds);
        assertEquals(1, ops.size());

        assertTrue(TransactionRecovery.finishLocalCommit(transactionId));
        assertTrue(TransactionRecovery.finishLocalCommit(transactionId));

        assertEquals(1, cache.getEntriesByIds(TestGlobals.PROJECT, TestGlobals.COLL, java.util.Set.of("dup")).size());
    }

    @Test
    public void test_a_partially_applied_startup_replay_keeps_its_collection_locked() throws Exception {
        final var transaction = bufferSlice("stuck-at-startup");
        final var transactionId = transaction.getTransactionId().toString();
        final var corrupt = new AdminTransactionEntry(transactionId, "client", 99, AdminTransactionEntry.OP_TYPE_SAVE,
                TestGlobals.PROJECT, "ghost-collection", document("unreachable"));
        AdminOperationHelper.saveTransactionOp(corrupt);
        transaction.getBufferedOpIds().add(corrupt.get_id());
        final var collIdentifier = Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL);
        TxCommitLog.recordLocalCommit(transactionId, transaction.getBufferedOpIds(), List.of(collIdentifier));
        TestUtils.releaseAllLocks();

        assertFalse(TransactionRecovery.finishLocalCommit(transactionId));

        final var locks = IocContainer.get(ResourceLocking.class);
        try {
            assertTrue(documentExists("stuck-at-startup"), "the op that landed before the corrupt one stays applied");
            assertTrue(locks.isWriteLockedByCurrentThread(collIdentifier),
                    "a replay that could not finish applying must keep its collection locked, not release it");
            assertTrue(TxCommitLog.isLocallyCommitted(transactionId),
                    "the local-commit marker must survive so a later attempt can retry the slice");
            assertEquals(2, AdminOperationHelper.readTransactionOps(transaction.getBufferedOpIds()).size(),
                    "the op slice must not be discarded while the replay is stuck");
        } finally {
            locks.releaseWrite(collIdentifier);
            TxCommitLog.clearLocalCommit(transactionId);
        }
    }

    @Test
    public void test_a_partially_applied_2pc_recovery_replay_keeps_its_collection_locked() throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        final var collIdentifier = Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL);
        final var goodOp = new AdminTransactionEntry(transactionId, "client", 0, AdminTransactionEntry.OP_TYPE_SAVE,
                TestGlobals.PROJECT, TestGlobals.COLL, document("prepared-doc"));
        AdminOperationHelper.saveTransactionOp(goodOp);
        final var corrupt = new AdminTransactionEntry(transactionId, "client", 1, AdminTransactionEntry.OP_TYPE_SAVE,
                TestGlobals.PROJECT, "ghost-collection", document("unreachable"));
        AdminOperationHelper.saveTransactionOp(corrupt);
        Tx2pcLog.recordParticipantPrepared(transactionId, "127.0.0.1:5000", List.of("127.0.0.1:5000"),
                List.of(collIdentifier));

        assertThrows(DurableReplayIncompleteException.class,
                () -> TransactionRecovery.resolveFromDurable(transactionId, true, 0L));

        final var locks = IocContainer.get(ResourceLocking.class);
        try {
            assertTrue(documentExists("prepared-doc"), "the op that landed before the corrupt one stays applied");
            assertTrue(locks.isWriteLockedByCurrentThread(collIdentifier),
                    "a 2PC recovery replay that could not finish applying must keep its collection locked");
            assertTrue(TxCommitLog.isLocallyCommitted(transactionId),
                    "the decided marker must survive so the next recovery round can retry the slice");
        } finally {
            locks.releaseWrite(collIdentifier);
            Tx2pcLog.deleteParticipantMarker(transactionId);
            TxCommitLog.clearLocalCommit(transactionId);
            AdminOperationHelper.deleteTransactionOps(List.of(goodOp.get_id(), corrupt.get_id()));
        }
    }

    @Test
    public void test_a_fully_applied_startup_replay_still_releases_its_lock() throws Exception {
        final var transaction = bufferSlice("released-at-startup");
        final var transactionId = transaction.getTransactionId().toString();
        final var collIdentifier = Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL);
        TxCommitLog.recordLocalCommit(transactionId, transaction.getBufferedOpIds(), List.of(collIdentifier));
        TestUtils.releaseAllLocks();

        assertTrue(TransactionRecovery.finishLocalCommit(transactionId));

        final var locks = IocContainer.get(ResourceLocking.class);
        assertTrue(documentExists("released-at-startup"));
        assertFalse(locks.isWriteLockedByCurrentThread(collIdentifier),
                "a replay that finishes applying must still release its lock, not hold it forever");
        assertFalse(TxCommitLog.isLocallyCommitted(transactionId));
    }

    @Test
    public void test_local_commit_marker_round_trips() throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        TxCommitLog.recordLocalCommit(transactionId, List.of("op1", "op2"), List.of("project|coll"));

        assertTrue(TxCommitLog.isLocallyCommitted(transactionId));
        assertTrue(TxCommitLog.localCommitTransactionIds().contains(transactionId));
        final var marker = TxCommitLog.readLocalCommitMarker(transactionId);
        assertNotNull(marker);
        assertEquals(List.of("op1", "op2"), marker.opIds());
        assertEquals(List.of("project|coll"), marker.collections());

        TxCommitLog.clearLocalCommit(transactionId);
        assertFalse(TxCommitLog.isLocallyCommitted(transactionId));
    }

    @Test
    public void test_reading_a_missing_marker_returns_null() throws Exception {
        org.junit.jupiter.api.Assertions.assertNull(TxCommitLog.readLocalCommitMarker(UUID.randomUUID().toString()));
    }
}
