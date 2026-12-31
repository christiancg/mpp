package org.ccg.mpp.cluster;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.ownership.OwnershipManager;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.conn.TxSession;
import org.ccg.mpp.ex.CollectionBusyException;
import org.ccg.mpp.ex.DurableReplayIncompleteException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.OutcomeMarkers;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.TriggerRunRecovery;
import org.ccg.mpp.ops.TwoPhaseParticipant;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.TxCommitLog;
import org.ccg.mpp.ops.tx.SliceStateMachine;

public class Tx2pcRecovery implements MembershipListener {
    private final Logger logger = Logger.logFor(Tx2pcRecovery.class);
    private final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final OwnershipManager ownershipManager = IocContainer.get(OwnershipManager.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);
    private final AtomicBoolean pendingRecovery = new AtomicBoolean();
    private final Set<String> drivenByCommit = ConcurrentHashMap.newKeySet();
    private final AtomicReference<Thread> recoveryThreadRef = new AtomicReference<>();
    private volatile ScheduledExecutorService recoveryThread = newRecoveryThread();
    private volatile boolean stopping;

    private enum Decision {
        COMMIT, ABORT, UNKNOWN
    }

    @Override
    public void onMembershipChanged(MembershipView view) {
        if (stopping) {
            logger.info("Skipping membership-triggered transaction recovery: this node is shutting down");
            return;
        }
        if (!pendingRecovery.compareAndSet(false, true)) {
            return;
        }
        try {
            recoveryThread.execute(() -> {
                pendingRecovery.set(false);
                try {
                    recover();
                } catch (Exception e) {
                    logger.warning("Membership-triggered transaction recovery failed: " + e.getMessage());
                }
            });
        } catch (RejectedExecutionException rejected) {
            pendingRecovery.set(false);
            logger.info("Skipping membership-triggered transaction recovery: this node is shutting down");
        }
    }

    public void start() {
        stopping = false;
        if (!clusterConfig.isEnabled() || clusterConfig.antiEntropyIntervalMs() <= 0) {
            return;
        }
        rememberOutcomeMarkers();
        final var interval = clusterConfig.antiEntropyIntervalMs();
        recoveryThread.scheduleWithFixedDelay(this::sweep, interval, interval, TimeUnit.MILLISECONDS);
    }

    private void rememberOutcomeMarkers() {
        try {
            OutcomeMarkers.rebuild();
        } catch (Exception e) {
            restoreInterruptFrom(e);
            logger.warning("Failed to read the transaction outcome markers at startup; the recovery sweep reads them"
                    + " instead: " + e.getMessage());
        }
    }

    public void stop() {
        stopping = true;
        final var stopped = recoveryThread;
        recoveryThread = newRecoveryThread();
        stopped.shutdownNow();
    }

    public void recoverNow() throws Exception {
        onRecoveryThread(() -> {
            recover();
            return null;
        }, 0L);
    }

    public <T> T onRecoveryThread(Callable<T> work, long timeoutMillis) throws Exception {
        if (Thread.currentThread() == recoveryThreadRef.get()) {
            return work.call();
        }
        final var future = recoveryThread.submit(work);
        try {
            return timeoutMillis > 0 ? future.get(timeoutMillis, TimeUnit.MILLISECONDS) : future.get();
        } catch (ExecutionException failed) {
            throw rethrowCause(failed);
        }
    }

    private static Exception rethrowCause(ExecutionException failed) {
        final var cause = failed.getCause();
        if (cause instanceof Error error) {
            throw error;
        }
        return cause instanceof Exception exception ? exception : failed;
    }

    private ScheduledExecutorService newRecoveryThread() {
        return Executors.newSingleThreadScheduledExecutor(recordingThreadFactory());
    }

    private ThreadFactory recordingThreadFactory() {
        final var virtualThreads = Thread.ofVirtual().name("tx2pc-recovery-", 0).factory();
        return runnable -> {
            final var thread = virtualThreads.newThread(runnable);
            recoveryThreadRef.set(thread);
            return thread;
        };
    }

    private void sweep() {
        try {
            recover();
            Tx2pcLog.garbageCollectOutcomes(clusterConfig.tombstoneRetentionMs());
            TriggerRunRecovery.sweep();
            reapAbandonedSessions();
            warnLongInDoubt();
        } catch (Throwable failure) {
            restoreInterruptFrom(failure);
            logger.warning("Transaction recovery sweep failed: " + failure.getMessage());
        }
    }

    private static void restoreInterruptFrom(Throwable failure) {
        if (failure instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    public void recover() {
        if (!clusterConfig.isEnabled()) {
            return;
        }
        recoverParticipants();
        recoverCommitting();
        recoverCoordinator();
    }

    private void recoverCommitting() {
        for (final var transactionId : TxCommitLog.localCommitTransactionIds()) {
            try {
                if (clientTracker.hasActiveTransaction(transactionId)) {
                    TwoPhaseParticipant.redriveOnLiveSession(transactionId, clusterConfig.replicationAckTimeoutMs());
                    continue;
                }
                TwoPhaseParticipant.resolveFromDurable(transactionId, true, clusterConfig.replicationAckTimeoutMs());
            } catch (CollectionBusyException | TimeoutException | DurableReplayIncompleteException busy) {
                logger.warning(
                        "Skipped finishing decided transaction " + transactionId + " this round: " + busy.getMessage());
            } catch (Throwable failure) {
                restoreInterruptFrom(failure);
                logger.warning("Failed to finish decided transaction " + transactionId + ": " + failure.getMessage());
            }
        }
    }

    private void recoverParticipants() {
        for (final var transactionId : Tx2pcLog.preparedTransactionIds()) {
            try {
                final var marker = Tx2pcLog.readParticipantMarker(transactionId);
                if (marker == null) {
                    continue;
                }
                final var decision = resolve(marker.coordinatorAddress(), marker.participants(), transactionId);
                switch (decision) {
                    case COMMIT, ABORT -> TwoPhaseParticipant.resolveFromDurable(transactionId,
                            decision == Decision.COMMIT, clusterConfig.replicationAckTimeoutMs());
                    default -> logger.info("Transaction " + transactionId + " still in-doubt; will retry");
                }
            } catch (CollectionBusyException | TimeoutException | DurableReplayIncompleteException busy) {
                logger.warning("Skipped recovering prepared transaction " + transactionId + " this round: "
                        + busy.getMessage());
            } catch (Throwable failure) {
                restoreInterruptFrom(failure);
                logger.warning("Failed to recover prepared transaction " + transactionId + ": " + failure.getMessage());
            }
        }
    }

    public void commitDriving(String transactionId) {
        drivenByCommit.add(transactionId);
    }

    public void commitDriven(String transactionId) {
        drivenByCommit.remove(transactionId);
    }

    private void recoverCoordinator() {
        for (final var transactionId : Tx2pcLog.committedTransactionIds()) {
            if (drivenByCommit.contains(transactionId)) {
                continue;
            }
            try {
                var allResolved = true;
                final var sessionId = Tx2pcLog.readCoordinatorSessionId(transactionId);
                for (final var address : Tx2pcLog.readCoordinatorParticipants(transactionId)) {
                    if (isSelf(address)) {
                        allResolved &= resolvedLocalCommitted(transactionId);
                    } else if (!sendCommit(address, sessionId, transactionId)) {
                        allResolved = false;
                    }
                }
                if (allResolved) {
                    Tx2pcLog.deleteCoordinatorMarker(transactionId);
                }
            } catch (CollectionBusyException | TimeoutException busy) {
                logger.warning("Skipped re-driving committed transaction " + transactionId + " this round: "
                        + busy.getMessage());
            } catch (Throwable failure) {
                restoreInterruptFrom(failure);
                logger.warning(
                        "Failed to re-drive committed transaction " + transactionId + ": " + failure.getMessage());
            }
        }
    }

    private boolean resolvedLocalCommitted(String transactionId) throws Exception {
        try {
            TwoPhaseParticipant.resolveFromDurable(transactionId, true, clusterConfig.replicationAckTimeoutMs());
            return true;
        } catch (DurableReplayIncompleteException incomplete) {
            logger.warning("Keeping the commit marker of " + transactionId + ": " + incomplete.getMessage());
            return false;
        }
    }

    private Decision resolve(String coordinatorAddress, List<String> participants, String transactionId) {
        final var fromCoordinator = statusFrom(coordinatorAddress, transactionId);
        if (fromCoordinator != null && fromCoordinator != Tx2pcLog.Status.NO_RECORD) {
            return switch (fromCoordinator) {
                case COMMITTED -> Decision.COMMIT;
                case ABORTED -> Decision.ABORT;
                default -> Decision.UNKNOWN;
            };
        }
        final var others = new LinkedHashSet<>(participants);
        membershipService.membershipView().peers(membershipService.getSelf())
                .forEach(peer -> others.add(peer.address().toString()));
        others.remove(coordinatorAddress);
        others.removeIf(this::isSelf);
        var aborted = false;
        var everyParticipantAnswered = true;
        for (final var other : others) {
            final var status = statusFrom(other, transactionId);
            if (status == Tx2pcLog.Status.COMMITTED) {
                return Decision.COMMIT;
            }
            aborted |= status == Tx2pcLog.Status.ABORTED;
            everyParticipantAnswered &= status != null || !participants.contains(other);
        }
        if (aborted) {
            return Decision.ABORT;
        }
        return fromCoordinator != null && mayPresumeAbort(transactionId, everyParticipantAnswered)
                ? Decision.ABORT
                : Decision.UNKNOWN;
    }

    private boolean mayPresumeAbort(String transactionId, boolean everyParticipantAnswered) {
        return clientTracker.hasActiveTransaction(transactionId)
                || everyParticipantAnswered && ownershipManager.hasQuorum();
    }

    private Tx2pcLog.Status statusFrom(String address, String transactionId) {
        if (isSelf(address)) {
            try {
                return Tx2pcLog.status(transactionId, address);
            } catch (Exception e) {
                return null;
            }
        }
        final var message = PeerRequest.message(ClusterMessageType.TX_STATUS);
        message.setTransactionId(transactionId);
        try {
            final var response = pool.request(NodeAddress.parse(address), message,
                    clusterConfig.replicationAckTimeoutMs());
            if (response.getType() == ClusterMessageType.TX_STATUS_ACK && response.getTxStatus() != null) {
                return Tx2pcLog.Status.valueOf(response.getTxStatus());
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private boolean sendCommit(String address, String sessionId, String transactionId) {
        final var message = PeerRequest.message(ClusterMessageType.COMMIT_TX);
        message.setTxSessionId(sessionId != null ? sessionId : transactionId);
        message.setTransactionId(transactionId);
        try {
            return pool.request(NodeAddress.parse(address), message, clusterConfig.replicationAckTimeoutMs())
                    .getType() == ClusterMessageType.COMMIT_TX_ACK;
        } catch (Exception e) {
            return false;
        }
    }

    // A forwarded slice holds its collection write locks from the moment it buffers an op until its
    // coordinator says commit or abort. When that word never comes -- the client vanished mid-commit, the edge
    // tore the transaction down locally, a forward failed after the slice was already buffered -- the locks are
    // stranded for the life of the process and every sweep, peer digest and write on that collection parks
    // behind them. Only a slice that has not prepared is reaped here: a prepared one is the 2PC protocol's to
    // resolve. The coordinator is asked rather than guessed at, and answers NO_RECORD only when it has neither
    // a durable record nor the transaction still open, so a merely slow coordinator is never cut off.
    void reapAbandonedSessions() {
        final var idleThreshold = clusterConfig.deadTimeoutMs();
        final var view = membershipService.membershipView();
        for (final var entry : clientTracker.txSessionsSnapshot().entrySet()) {
            try {
                reapIfAbandoned(entry.getKey(), entry.getValue(), view, idleThreshold);
            } catch (Exception e) {
                logger.warning("Failed to inspect forwarded transaction session: " + e.getMessage());
            }
        }
    }

    private void reapIfAbandoned(String sessionId, TxSession session, MembershipView view, long idleThreshold) {
        if (clientTracker.millisSinceLastCommand(session.clientId()) < idleThreshold) {
            return;
        }
        final var transaction = clientTracker.getActiveTransaction(session.clientId());
        if (transaction == null) {
            return;
        }
        final var transactionId = transaction.getTransactionId().toString();
        if (SliceStateMachine.isFenced(transactionId)) {
            return;
        }
        final var edge = session.edgeNodeId() != null ? view.find(session.edgeNodeId()) : null;
        if (edge == null) {
            return;
        }
        final var status = statusFrom(edge.address().toString(), transactionId);
        if (status == Tx2pcLog.Status.NO_RECORD || status == Tx2pcLog.Status.ABORTED) {
            logger.warning("Rolling back forwarded transaction " + transactionId + ": its coordinator " + edge.address()
                    + " reports " + status + ". The collection locks it held are released.");
            TransactionOperationHelper.abandonSession(sessionId);
        }
    }

    private void warnLongInDoubt() {
        final var threshold = clusterConfig.deadTimeoutMs();
        final var now = System.currentTimeMillis();
        for (final var transactionId : Tx2pcLog.preparedTransactionIds()) {
            try {
                final var marker = Tx2pcLog.readParticipantMarker(transactionId);
                if (marker != null && marker.preparedAt() > 0 && now - marker.preparedAt() > threshold) {
                    logger.warning(
                            "Transaction " + transactionId + " has been in-doubt for " + (now - marker.preparedAt())
                                    + "ms; use RESOLVE_TRANSACTION to force a decision if its coordinator is gone");
                }
            } catch (Exception e) {
                logger.warning("Failed to inspect in-doubt transaction " + transactionId + ": " + e.getMessage());
            }
        }
    }

    private boolean isSelf(String address) {
        final var self = membershipService.getSelf();
        return self != null && self.address().toString().equals(address);
    }
}
