package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.TxCommitLog;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.StartTransactionRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TransactionRecordCalls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TransactionOperationHelperReapTest {
    private static final String STRANDED = TestGlobals.PROJECT + Globals.COLL_IDENTIFIER_SEPARATOR + "stranded";

    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private UUID clientId;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.resetClients();
        clientId = clientTracker.addClient(TestUtils.clientSocket());
    }

    @AfterEach
    public void tearDown() throws Exception {
        clientTracker.removeById(clientId);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void openTransactionWithOneWrite(String id) {
        processor.processMessage(new StartTransactionRequest(), clientId);
        final var save = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString(id));
        save.setDocument(object);
        save.set_id(id);
        processor.processMessage(save, clientId);
    }

    private static boolean writableFromAnotherThread() throws Exception {
        final var locks = IocContainer.get(ResourceLocking.class);
        final var free = new boolean[1];
        final var probe = Thread.ofPlatform().start(() -> {
            free[0] = locks.tryLockWrite(TestGlobals.PROJECT, TestGlobals.COLL);
            if (free[0]) {
                locks.releaseWrite(TestGlobals.PROJECT, TestGlobals.COLL);
            }
        });
        probe.join(5000);
        return free[0];
    }

    @Test
    public void test_reap_releases_locks_and_clears_the_registration() throws Exception {
        openTransactionWithOneWrite("reaped");
        final var opIds = List.copyOf(clientTracker.getActiveTransaction(clientId).getBufferedOpIds());
        assertFalse(writableFromAnotherThread());

        assertTrue(TransactionOperationHelper.reapIdleTransaction(clientId));

        assertNull(clientTracker.getActiveTransaction(clientId));
        assertTrue(writableFromAnotherThread());
        assertTrue(AdminOperationHelper.readTransactionOps(opIds).isEmpty());
    }

    @Test
    public void test_reap_of_a_fenced_transaction_changes_nothing() throws Exception {
        openTransactionWithOneWrite("fenced");
        final var transaction = clientTracker.getActiveTransaction(clientId);
        final var transactionId = transaction.getTransactionId().toString();
        TransactionRecordCalls.persistBufferedOps(transaction);
        TxCommitLog.recordLocalCommit(transactionId, transaction.getBufferedOpIds(),
                List.of(Cache.getCollectionIdentifier(TestGlobals.PROJECT, TestGlobals.COLL)));
        try {
            assertFalse(TransactionOperationHelper.isReapable(clientId));

            assertFalse(TransactionOperationHelper.reapIdleTransaction(clientId));

            assertNotNull(clientTracker.getActiveTransaction(clientId));
            assertTrue(TxCommitLog.isLocallyCommitted(transactionId));
            assertFalse(writableFromAnotherThread());
            assertEquals(1, AdminOperationHelper.readTransactionOps(transaction.getBufferedOpIds()).size());
        } finally {
            TxCommitLog.clearLocalCommit(transactionId);
        }
    }

    @Test
    public void test_reap_that_strands_a_lock_keeps_the_registration() throws Exception {
        processor.processMessage(new StartTransactionRequest(), clientId);
        final var transaction = clientTracker.getActiveTransaction(clientId);
        final var held = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final var owner = Thread.ofPlatform().start(() -> {
            try {
                locks.lockWrite(STRANDED);
                held.countDown();
                release.await();
                locks.releaseWrite(STRANDED);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS));
            transaction.getHeldLocks().add(STRANDED);

            assertFalse(TransactionOperationHelper.reapIdleTransaction(clientId));

            assertNotNull(clientTracker.getActiveTransaction(clientId));
            assertTrue(transaction.getHeldLocks().contains(STRANDED));
        } finally {
            release.countDown();
            owner.join(5000);
        }
    }

    @Test
    public void test_reap_without_a_transaction_returns_true() {
        assertTrue(TransactionOperationHelper.reapIdleTransaction(clientId));
        assertFalse(TransactionOperationHelper.isReapable(clientId));
    }

    @Test
    public void test_only_a_live_transaction_is_reapable() {
        processor.processMessage(new StartTransactionRequest(), clientId);
        final var transaction = clientTracker.getActiveTransaction(clientId);

        assertTrue(TransactionOperationHelper.isReapable(clientId));
        transaction.markAborted();
        assertFalse(TransactionOperationHelper.isReapable(clientId));
    }
}
