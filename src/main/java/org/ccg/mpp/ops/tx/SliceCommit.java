package org.ccg.mpp.ops.tx;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.cluster.ClusterCoordinator;
import org.ccg.mpp.cluster.ReplicationOutcome;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.TxCommitLog;

public final class SliceCommit {
    public enum Result {
        COMMITTED, REPLICATION_TIMEOUT, HALF_APPLIED
    }

    private static final Logger logger = Logger.logFor(SliceCommit.class);
    private static final ClusterCoordinator coordinator = IocContainer.get(ClusterCoordinator.class);
    private static final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);

    private SliceCommit() {
    }

    public static void begin(Transaction transaction) throws Exception {
        begin(transaction, List.of());
    }

    public static void begin(Transaction transaction, List<AdminTransactionEntry> alsoRecord) throws Exception {
        final var transactionId = transaction.getTransactionId().toString();
        final var inserts = new ArrayList<AdminTransactionEntry>();
        if (!transaction.areOpsDurable()) {
            inserts.addAll(transaction.getPendingOps());
        }
        inserts.addAll(alsoRecord);
        if (!TxCommitLog.isLocallyCommitted(transactionId)) {
            inserts.add(TxCommitLog.localCommitMarker(transactionId, transaction.getBufferedOpIds(),
                    new ArrayList<>(transaction.getHeldLocks())));
        }
        AdminOperationHelper.writeTransactionRecords(inserts, List.of(Tx2pcLog.participantMarkerId(transactionId)));
        transaction.markOpsDurable();
    }

    public static void beginFromDurable(String transactionId, Tx2pcLog.ParticipantMarker marker) throws Exception {
        if (TxCommitLog.isLocallyCommitted(transactionId)) {
            return;
        }
        final var opIds = marker == null || marker.opIds() == null
                ? Tx2pcLog.sliceOpIds(transactionId)
                : marker.opIds();
        AdminOperationHelper.writeTransactionRecords(
                List.of(TxCommitLog.localCommitMarker(transactionId, opIds,
                        marker == null ? List.of() : marker.collections())),
                List.of(Tx2pcLog.participantMarkerId(transactionId)));
    }

    public static Result finish(Transaction transaction, List<AdminTransactionEntry> ops, String actingUser,
            boolean recordsOutcome) throws Exception {
        final var transactionId = transaction.getTransactionId().toString();
        coordinator.reserveTransactionTombstones(transaction);
        final var groups = CommitWriteGroups.plan(ops);
        final VersionedApply applier;
        final boolean applied;
        final boolean durable;
        try (var batch = listenManager.openBatch(transaction.getHeldLocks())) {
            applier = new VersionedApply(batch);
            applier.groupWritesIn(groups);
            try {
                applied = TransactionRecovery.applyAllWithRetry(ops, transactionId, applier);
            } finally {
                durable = groups.settle();
            }
        }
        if (!applied || !durable) {
            locks.fence(transaction.getHeldLocks());
            return Result.HALF_APPLIED;
        }
        final var stagedTriggers = CommittedOpTriggers.stage(ops, actingUser, transaction.getTriggerDepth(),
                transaction, applier.outcomes(), transactionId);
        AdminOperationHelper.writeTransactionRecords(
                recordsOutcome ? List.of(Tx2pcLog.outcomeMarker(transactionId, true, null)) : List.of(),
                clearedBy(transactionId, ops));
        stagedTriggers.submitAll();
        if (coordinator.replicateTransaction(transaction) != ReplicationOutcome.TIMEOUT) {
            return Result.COMMITTED;
        }
        if (recordsOutcome) {
            recordReplicationTimeout(transactionId);
        }
        return Result.REPLICATION_TIMEOUT;
    }

    private static List<String> clearedBy(String transactionId, List<AdminTransactionEntry> ops) {
        final var cleared = new ArrayList<String>(ops.size() + 2);
        cleared.add(Tx2pcLog.participantMarkerId(transactionId));
        cleared.add(TxCommitLog.markerId(transactionId));
        for (final var op : ops) {
            cleared.add(op.get_id());
        }
        return cleared;
    }

    private static void recordReplicationTimeout(String transactionId) {
        try {
            Tx2pcLog.recordOutcome(transactionId, true, ErrorCode.REPLICATION_TIMEOUT.getCode());
        } catch (Exception e) {
            logger.warning(
                    "Transaction " + transactionId + " committed, but its replication timeout was not recorded; a"
                            + " re-sent COMMIT will answer OK: " + e.getMessage());
        }
    }
}
