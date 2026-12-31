package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ex.DurableReplayIncompleteException;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.tx.TransactionRecovery;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;

public class VersionedPreparedReplayTest extends VersionedReplaySupport {
    private static final String LATE_COLL = "late-coll";

    private void commitPrepared(String transactionId) throws Exception {
        TransactionRecovery.resolveFromDurable(transactionId, true, 0L);
    }

    @Test
    public void test_a_prepared_replay_finishes_its_own_prefix() throws Exception {
        clustered(true);
        final var transactionId = UUID.randomUUID().toString();
        final var first = preparedSave(transactionId, 0, document("prep", "first"));
        preparedSave(transactionId, 1, document("prep", "second"));
        markPrepared(transactionId);
        applyPrefix(List.of(first.get_id()), 1);

        commitPrepared(transactionId);

        assertEquals("second", valueOf("prep"));
        assertFalse(Tx2pcLog.isPrepared(transactionId));
    }

    @Test
    public void test_a_prepared_replay_leaves_a_write_made_after_the_prepare() throws Exception {
        clustered(true);
        final var transactionId = UUID.randomUUID().toString();
        preparedSave(transactionId, 0, document("foreign", "mine"));
        markPrepared(transactionId);
        foreignWrite("foreign", "theirs");

        commitPrepared(transactionId);

        assertEquals("theirs", valueOf("foreign"));
    }

    @Test
    public void test_a_prepared_replay_leaves_a_foreign_write_to_a_multi_op_id() throws Exception {
        clustered(true);
        final var transactionId = UUID.randomUUID().toString();
        preparedSave(transactionId, 0, document("prepForeign", "first"));
        preparedSave(transactionId, 1, document("prepForeign", "second"));
        markPrepared(transactionId);
        foreignWrite("prepForeign", "theirs");

        commitPrepared(transactionId);

        assertEquals("theirs", valueOf("prepForeign"));
    }

    @Test
    public void test_a_foreign_delete_after_the_prepare_is_not_undone() throws Exception {
        clustered(true);
        final var transactionId = UUID.randomUUID().toString();
        preparedSave(transactionId, 0, document("deletedLater", "mine"));
        markPrepared(transactionId);
        fs.tombstones().append(TestGlobals.PROJECT, TestGlobals.COLL, "deletedLater", clock.next());

        commitPrepared(transactionId);

        assertNull(valueOf("deletedLater"));
    }

    @Test
    public void test_an_id_deleted_before_the_prepare_is_recreated() throws Exception {
        clustered(true);
        final var transactionId = UUID.randomUUID().toString();
        fs.tombstones().append(TestGlobals.PROJECT, TestGlobals.COLL, "deletedEarlier", clock.next());
        preparedSave(transactionId, 0, document("deletedEarlier", "mine"));
        markPrepared(transactionId);

        commitPrepared(transactionId);

        assertEquals("mine", valueOf("deletedEarlier"));
    }

    @Test
    public void test_an_id_the_slice_deleted_itself_before_saving_ends_at_the_save() throws Exception {
        clustered(true);
        foreignWrite("ownDelete", "before");
        final var transactionId = UUID.randomUUID().toString();
        final var deletedId = new JsonObject();
        deletedId.add(Globals.PK_FIELD, new JsonString("ownDelete"));
        final var delete = preparedOp(transactionId, 0, AdminTransactionEntry.OP_TYPE_DELETE, deletedId);
        preparedSave(transactionId, 1, document("ownDelete", "mine"));
        markPrepared(transactionId);
        applyPrefix(List.of(delete.get_id()), 1);
        fs.tombstones().append(TestGlobals.PROJECT, TestGlobals.COLL, "ownDelete", delete.versionAt(0));

        commitPrepared(transactionId);

        assertEquals("mine", valueOf("ownDelete"));
    }

    @Test
    public void test_a_replay_that_cannot_read_its_tombstones_applies_nothing_and_stays_prepared() throws Exception {
        clustered(true);
        final var transactionId = UUID.randomUUID().toString();
        preparedSave(transactionId, 0, document("unreadableTombstones", "mine"));
        markPrepared(transactionId);
        final var tombstones = new File(TestUtils.getDataPath(fs), TestGlobals.PROJECT + File.separator
                + TestGlobals.COLL + File.separator + TestGlobals.COLL + "-tombstones.idx");
        Files.deleteIfExists(tombstones.toPath());
        assertTrue(tombstones.mkdirs(), "a directory in place of the tombstone file makes its read fail");
        try {
            assertThrows(Exception.class, () -> commitPrepared(transactionId));

            assertNull(valueOf("unreadableTombstones"));
            assertTrue(org.ccg.mpp.ops.TxCommitLog.isLocallyCommitted(transactionId),
                    "the slice stays decided for a retry");
        } finally {
            assertTrue(tombstones.delete());
        }
    }

    @Test
    public void test_a_failed_then_successful_replay_leaves_no_write_lock_held() throws Exception {
        final var transactionId = UUID.randomUUID().toString();
        preparedSave(transactionId, 0, document("retried", "v"));
        final var late = new AdminTransactionEntry(transactionId, "client", 1, AdminTransactionEntry.OP_TYPE_SAVE,
                TestGlobals.PROJECT, LATE_COLL, document("late", "v"));
        AdminOperationHelper.saveTransactionOp(late);
        markPrepared(transactionId);

        assertThrows(DurableReplayIncompleteException.class,
                () -> TransactionRecovery.resolveFromDurable(transactionId, true, 1000L));
        assertTrue(locks.isWriteLockedByCurrentThread(collIdentifier), "the failed attempt keeps its lock by design");

        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, LATE_COLL));
        fs.createCollectionFile(TestGlobals.PROJECT, LATE_COLL);
        TransactionRecovery.resolveFromDurable(transactionId, true, 1000L);

        assertFalse(Tx2pcLog.isPrepared(transactionId));
        assertFalse(locks.isWriteLockedByCurrentThread(collIdentifier),
                "a retry on the same thread must not leave the earlier attempt's hold behind");
        final var otherThread = new boolean[1];
        final var probe = Thread.ofPlatform().start(() -> {
            otherThread[0] = locks.tryLockWrite(TestGlobals.PROJECT, TestGlobals.COLL);
            if (otherThread[0]) {
                locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
            }
        });
        probe.join();
        assertTrue(otherThread[0], "another writer must be able to take the collection after the retry");
    }
}
