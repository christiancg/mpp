package org.ccg.mpp.ops.tx;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.ClusterConfig;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ex.DurableReplayIncompleteException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.TriggerRunRecovery;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.TxCommitLog;

public final class TransactionRecovery {
    private static final int COMMIT_APPLY_ATTEMPTS = 3;
    private static final Logger logger = Logger.logFor(TransactionRecovery.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private static final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private static final String OPS_NOT_APPLIED = "its ops did not all apply";
    private static final String OPS_MISSING = "some of its op records are missing";

    private TransactionRecovery() {
    }

    private static void commitPreparedFromDurable(String transactionId, Tx2pcLog.ParticipantMarker marker,
            long timeoutMillis) throws Exception {
        final var expected = marker == null ? null : marker.opIds();
        if (incomplete(transactionId, expected)) {
            throw new DurableReplayIncompleteException(transactionId, OPS_MISSING);
        }
        SliceCommit.beginFromDurable(transactionId, marker);
        if (!replayDurableSlice(transactionId, marker == null ? List.of() : marker.collections(), expected,
                timeoutMillis)) {
            throw new DurableReplayIncompleteException(transactionId, OPS_NOT_APPLIED);
        }
    }

    private static boolean incomplete(String transactionId, List<String> expectedOpIds) {
        if (expectedOpIds == null) {
            return false;
        }
        final var present = new HashSet<>(Tx2pcLog.sliceOpIds(transactionId));
        final var missing = expectedOpIds.stream().filter(id -> !present.contains(id)).toList();
        if (missing.isEmpty()) {
            return false;
        }
        logger.error("Transaction " + transactionId + " is missing " + missing.size() + " of its "
                + expectedOpIds.size() + " durable op record(s) (" + missing.getFirst()
                + (missing.size() > 1 ? ", ..." : "")
                + "); none of its remaining ops is applied and its records are kept for an operator to inspect");
        return true;
    }

    private static boolean replayDurableSlice(String transactionId, List<String> collections,
            List<String> expectedOpIds, long timeoutMillis) throws Exception {
        locks.acquireWriteLocksNotHeld(collections, timeoutMillis);
        if (incomplete(transactionId, expectedOpIds)) {
            locks.fence(collections);
            logger.error("Transaction " + transactionId + " may be partly applied; its collections stay locked until an"
                    + " operator resolves its records");
            return false;
        }
        var finished = false;
        try {
            final var ops = AdminOperationHelper.readTransactionOps(Tx2pcLog.sliceOpIds(transactionId));
            ops.sort(Comparator.comparingLong(AdminTransactionEntry::getSeq));
            final var reconstructed = new Transaction(UUID.fromString(transactionId), UUID.randomUUID());
            reconstructed.setTriggerDepth(triggerDepthOf(ops));
            collections.forEach(reconstructed::addHeldLock);
            for (final var op : ops) {
                recordIntoOverlay(reconstructed, op);
            }
            finished = SliceCommit.finish(reconstructed, ops, actingUserOf(ops),
                    clusterConfig.isEnabled()) != SliceCommit.Result.HALF_APPLIED;
            if (!finished) {
                logger.error("Transaction " + transactionId
                        + " could not finish its durable replay; its collections stay locked pending a retry");
            }
            return finished;
        } catch (Exception e) {
            logger.error("Transaction " + transactionId
                    + " could not finish its durable replay; its collections stay locked pending a retry", e);
            throw e;
        } finally {
            if (finished) {
                locks.releaseWriteLocksHeldByCurrentThread(collections);
            }
        }
    }

    private static String actingUserOf(List<AdminTransactionEntry> ops) {
        for (final var op : ops) {
            if (!op.getActingUser().isEmpty()) {
                return op.getActingUser();
            }
        }
        return null;
    }

    private static void abortFromDurable(String transactionId) throws Exception {
        final var orphanedRuns = TriggerRunRecovery.consumedBySlice(transactionId);
        recordAborted(transactionId, Tx2pcLog.sliceOpIds(transactionId));
        TriggerRunRecovery.requeueRuns(orphanedRuns);
    }

    public static void resolveFromDurable(String transactionId, boolean commit, long timeoutMillis) throws Exception {
        final var state = SliceStateMachine.stateOf(transactionId, null);
        if (state == SliceStateMachine.State.COMMITTING && !commit) {
            throw new DurableReplayIncompleteException(transactionId, "its commit was already decided");
        }
        if (state == SliceStateMachine.State.COMMITTING) {
            final var marker = TxCommitLog.readLocalCommitMarker(transactionId);
            if (!replayDurableSlice(transactionId, marker == null ? List.of() : marker.collections(),
                    marker == null ? null : marker.opIds(), timeoutMillis)) {
                throw new DurableReplayIncompleteException(transactionId, OPS_NOT_APPLIED);
            }
        } else if (state == SliceStateMachine.State.PREPARED && commit) {
            commitPreparedFromDurable(transactionId, Tx2pcLog.readParticipantMarker(transactionId), timeoutMillis);
        } else if (state == SliceStateMachine.State.PREPARED) {
            abortFromDurable(transactionId);
        }
    }

    public static void recordAborted(String transactionId, List<String> opIds) throws Exception {
        final var cleared = new ArrayList<String>(opIds.size() + 1);
        cleared.add(Tx2pcLog.participantMarkerId(transactionId));
        cleared.addAll(opIds);
        AdminOperationHelper.writeTransactionRecords(List.of(Tx2pcLog.outcomeMarker(transactionId, false, null)),
                cleared);
    }

    private static int triggerDepthOf(List<AdminTransactionEntry> ops) {
        var depth = 0;
        for (final var op : ops) {
            depth = Math.max(depth, op.getTriggerDepth());
        }
        return depth;
    }

    public static void recordIntoOverlay(Transaction transaction, AdminTransactionEntry op) {
        final var collIdentifier = Cache.getCollectionIdentifier(op.getTargetProject(), op.getTargetCollection());
        if (!op.getInsertedIds().isEmpty()) {
            transaction.recordInserts(op.getSeq(), op.getInsertedIds());
        }
        switch (op.getOpType()) {
            case AdminTransactionEntry.OP_TYPE_SAVE, AdminTransactionEntry.OP_TYPE_BULK_SAVE -> {
                final var objects = op.savedObjects();
                for (var i = 0; i < objects.size(); i++) {
                    final var obj = objects.get(i);
                    transaction.recordSave(collIdentifier, obj.get(Globals.PK_FIELD).asJsonString().getValue(), obj,
                            op.versionAt(i));
                }
            }
            case AdminTransactionEntry.OP_TYPE_DELETE ->
                transaction.recordDelete(collIdentifier, op.targetId(), op.versionAt(0));
            default -> {
                // markers never appear in the slice op id list
            }
        }
    }

    // Records of an in-doubt 2PC transaction (PREPARED or COMMITTED marker) are preserved for recovery.
    public static void cleanupOrphansAtStartup() throws Exception {
        finishLocalCommitsAtStartup();
        final var inDoubt = new HashSet<String>();
        inDoubt.addAll(Tx2pcLog.preparedTransactionIds());
        inDoubt.addAll(Tx2pcLog.committedTransactionIds());
        // Retained outcome markers (for cooperative termination) must also survive restart cleanup.
        inDoubt.addAll(Tx2pcLog.outcomeTransactionIds());
        // A failed local-commit replay keeps its marker and slice so the next restart can retry a commit
        // that was already decided.
        inDoubt.addAll(TxCommitLog.localCommitTransactionIds());
        final var orphans = cache.getTransactionPkIndexes().keySet().stream()
                .filter(id -> !inDoubt.contains(transactionIdOf(id))).toList();
        if (orphans.isEmpty()) {
            return;
        }
        AdminOperationHelper.deleteTransactionOps(orphans);
        logger.info("Removed " + orphans.size() + " orphaned transaction operation(s) at startup");
    }

    // Runs before the orphan sweep so a decided commit is completed rather than discarded with the
    // undecided ones.
    private static void finishLocalCommitsAtStartup() {
        for (final var transactionId : TxCommitLog.localCommitTransactionIds()) {
            try {
                if (finishLocalCommit(transactionId)) {
                    logger.info(
                            "Finished transaction " + transactionId + " that was interrupted mid-commit at startup");
                } else {
                    logger.warning("Transaction " + transactionId
                            + " is still stuck mid-commit after startup recovery; its collections stay locked");
                }
            } catch (Throwable failure) {
                logger.error("Failed to finish interrupted transaction " + transactionId + " at startup", failure);
            }
        }
    }

    public static boolean finishLocalCommit(String transactionId) throws Exception {
        final var marker = TxCommitLog.readLocalCommitMarker(transactionId);
        return replayDurableSlice(transactionId, marker == null ? List.of() : marker.collections(),
                marker == null ? null : marker.opIds(), 0L);
    }

    private static String transactionIdOf(String recordId) {
        final var sep = recordId.lastIndexOf(Globals.COLL_IDENTIFIER_SEPARATOR);
        return sep > 0 ? recordId.substring(0, sep) : recordId;
    }

    public static boolean applyAllWithRetry(List<AdminTransactionEntry> ops, String transactionId,
            VersionedApply applier) {
        var next = 0;
        for (var attempt = 1; attempt <= COMMIT_APPLY_ATTEMPTS; attempt++) {
            try {
                while (next < ops.size()) {
                    applier.apply(ops.get(next));
                    next++;
                }
                return true;
            } catch (Exception e) {
                logger.warning("Transaction " + transactionId + " failed to apply op " + next + " on attempt " + attempt
                        + ": " + e.getMessage());
            }
        }
        return false;
    }
}
