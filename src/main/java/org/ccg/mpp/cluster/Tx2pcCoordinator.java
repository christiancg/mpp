package org.ccg.mpp.cluster;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.ccg.mpp.cluster.membership.MembershipService;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.ex.LoggedWriteNotAppliedException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.TwoPhaseParticipant;
import org.ccg.mpp.ops.Tx2pcLog;
import org.ccg.mpp.ops.resp.OperationResponse;

/**
 * The commit decision is recorded durably ({@link Tx2pcLog}) before COMMIT is driven, which is what
 * recovery relies on; any no vote or unreachable participant aborts them all.
 */
public class Tx2pcCoordinator {
    private final Logger logger = Logger.logFor(Tx2pcCoordinator.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final MembershipService membershipService = IocContainer.get(MembershipService.class);
    private final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);
    private final Tx2pcDirectory tx2pcDirectory = IocContainer.get(Tx2pcDirectory.class);
    private final Tx2pcRecovery tx2pcRecovery = IocContainer.get(Tx2pcRecovery.class);

    public OperationResponse commit(UUID clientId) {
        final var transaction = clientTracker.getActiveTransaction(clientId);
        if (transaction == null) {
            return new OperationResponse(OperationType.COMMIT_TRANSACTION, ErrorCode.NO_ACTIVE_TRANSACTION);
        }
        final var transactionId = transaction.getTransactionId().toString();
        final var sessionId = clientId.toString();
        final var local = clientTracker.hasLocalSlice(clientId);
        final var remotes = new ArrayList<>(clientTracker.transactionParticipants(clientId));
        final var selfAddress = membershipService.getSelf().address().toString();
        final var participants = new ArrayList<>(remotes);
        if (local) {
            participants.add(selfAddress);
        }

        final var yes = prepareAll(clientId, sessionId, transactionId, local, remotes, selfAddress, participants);
        if (!yes) {
            abortAll(clientId, sessionId, transactionId, local, remotes);
            finishEdge(clientId, local);
            return new OperationResponse(OperationType.COMMIT_TRANSACTION, ErrorCode.TRANSACTION_ABORTED);
        }
        tx2pcRecovery.commitDriving(transactionId);
        try {
            return decideAndDrive(clientId, sessionId, transactionId, local, remotes, participants);
        } finally {
            tx2pcRecovery.commitDriven(transactionId);
        }
    }

    private OperationResponse decideAndDrive(UUID clientId, String sessionId, String transactionId, boolean local,
            List<String> remotes, List<String> participants) {
        var localApplied = true;
        if (local) {
            final var localResult = TwoPhaseParticipant.commitPrepared(clientId,
                    List.of(Tx2pcLog.coordinatorMarker(transactionId, sessionId, participants)));
            if (!Tx2pcLog.isCommitted(transactionId)
                    && ErrorCode.TRANSACTION_HALF_APPLIED.getCode().equals(localResult.getErrorCode())) {
                logger.error("The 2PC commit decision for " + transactionId + " may have been logged although it is not"
                        + " recorded yet; answering indeterminate and leaving the slices to recovery: "
                        + localResult.getMessage());
                return new OperationResponse(OperationType.COMMIT_TRANSACTION, ErrorCode.TRANSACTION_INDETERMINATE);
            }
            if (!Tx2pcLog.isCommitted(transactionId)) {
                logger.error("Failed to record the 2PC commit decision for " + transactionId
                        + " with the coordinator's own" + " slice: " + localResult.getMessage());
                return new OperationResponse(OperationType.COMMIT_TRANSACTION, ErrorCode.ERROR_PROCESSING_TRANSACTION);
            }
            localApplied = localResult.getStatus() == OperationStatus.OK;
            if (!localApplied) {
                logger.error("The coordinator's own slice of " + transactionId
                        + " failed to apply; keeping the commit marker for recovery to re-drive");
            }
        } else {
            final var notRecorded = recordDecision(transactionId, sessionId, participants);
            if (notRecorded != null) {
                return new OperationResponse(OperationType.COMMIT_TRANSACTION, notRecorded);
            }
        }
        final var allAcked = sendToAll(remotes, ClusterMessageType.COMMIT_TX, sessionId, transactionId,
                ClusterMessageType.COMMIT_TX_ACK, null);
        if (allAcked && localApplied) {
            deleteCoordinatorMarkerQuietly(transactionId);
        } else {
            logger.warning("Not every participant acknowledged the commit of " + transactionId
                    + "; keeping the commit marker so recovery can re-drive it");
        }
        finishEdge(clientId, local);
        return localApplied
                ? OperationResponse.ok(OperationType.COMMIT_TRANSACTION, "Transaction committed")
                : new OperationResponse(OperationType.COMMIT_TRANSACTION, ErrorCode.TRANSACTION_INDETERMINATE);
    }

    private ErrorCode recordDecision(String transactionId, String sessionId, List<String> participants) {
        try {
            Tx2pcLog.recordCoordinatorCommit(transactionId, sessionId, participants);
            return null;
        } catch (Exception e) {
            logger.error("Failed to record the 2PC commit decision for " + transactionId, e);
            return unlessLogged(e);
        }
    }

    private static ErrorCode unlessLogged(Exception failure) {
        return LoggedWriteNotAppliedException.isCauseOf(failure)
                ? ErrorCode.TRANSACTION_INDETERMINATE
                : ErrorCode.ERROR_PROCESSING_TRANSACTION;
    }

    public OperationResponse forceResolve(String transactionId, boolean commit) {
        final var self = membershipService.getSelf();
        final var others = new LinkedHashSet<String>();
        membershipService.membershipView().peers(self).forEach(peer -> others.add(peer.address().toString()));
        try {
            others.addAll(tx2pcDirectory.participantsOf(transactionId));
            if (self != null) {
                others.remove(self.address().toString());
            }
            if (commit && !Tx2pcLog.isCommitted(transactionId)) {
                Tx2pcLog.recordCoordinatorCommit(transactionId, null, List.copyOf(others));
            }
            final var budget = clusterConfig.replicationAckTimeoutMs();
            tx2pcRecovery.onRecoveryThread(() -> {
                TwoPhaseParticipant.resolveFromDurable(transactionId, commit, budget);
                if (commit && !Tx2pcLog.hasOutcome(transactionId)) {
                    Tx2pcLog.recordOutcome(transactionId, true, null);
                }
                return null;
            }, budget);
        } catch (Exception e) {
            logger.error("Failed to force-resolve transaction " + transactionId, e);
            return new OperationResponse(OperationType.RESOLVE_TRANSACTION, unlessLogged(e));
        }
        final var type = commit ? ClusterMessageType.COMMIT_TX : ClusterMessageType.ABORT_TX;
        final var ack = commit ? ClusterMessageType.COMMIT_TX_ACK : ClusterMessageType.ABORT_TX_ACK;
        var allAcked = true;
        for (final var address : others) {
            allAcked &= send(address, type, transactionId, transactionId, ack, null);
        }
        if (commit && !allAcked) {
            logger.warning("Not every participant acknowledged the forced commit of " + transactionId
                    + "; keeping the commit marker so recovery can re-drive it");
        }
        return OperationResponse.ok(OperationType.RESOLVE_TRANSACTION,
                "Transaction " + (commit ? "committed" : "aborted"));
    }

    public OperationResponse rollback(UUID clientId) {
        final var transaction = clientTracker.getActiveTransaction(clientId);
        if (transaction == null) {
            return new OperationResponse(OperationType.ROLLBACK_TRANSACTION, ErrorCode.NO_ACTIVE_TRANSACTION);
        }
        final var transactionId = transaction.getTransactionId().toString();
        final var sessionId = clientId.toString();
        final var local = clientTracker.hasLocalSlice(clientId);
        final var remotes = new ArrayList<>(clientTracker.transactionParticipants(clientId));
        abortAll(clientId, sessionId, transactionId, local, remotes);
        finishEdge(clientId, local);
        return OperationResponse.ok(OperationType.ROLLBACK_TRANSACTION, "Transaction rolled back");
    }

    private boolean prepareAll(UUID clientId, String sessionId, String transactionId, boolean local,
            ArrayList<String> remotes, String selfAddress, List<String> participants) {
        if (local && !TwoPhaseParticipant.prepare(clientId, selfAddress, participants)) {
            return false;
        }
        return sendToAll(remotes, ClusterMessageType.PREPARE_TX, sessionId, transactionId,
                ClusterMessageType.PREPARE_TX_ACK, participants);
    }

    private boolean sendToAll(List<String> addresses, ClusterMessageType type, String sessionId, String transactionId,
            ClusterMessageType expectedAck, List<String> participants) {
        if (addresses.isEmpty()) {
            return true;
        }
        final var allAcked = new AtomicBoolean(true);
        final var done = new CountDownLatch(addresses.size());
        for (final var address : addresses) {
            Thread.ofVirtual().name("cluster-2pc").start(() -> {
                try {
                    if (!send(address, type, sessionId, transactionId, expectedAck, participants)) {
                        allAcked.set(false);
                    }
                } finally {
                    done.countDown();
                }
            });
        }
        try {
            if (!done.await(clusterConfig.replicationAckTimeoutMs(), TimeUnit.MILLISECONDS)) {
                allAcked.set(false);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            allAcked.set(false);
        }
        return allAcked.get();
    }

    private void abortAll(UUID clientId, String sessionId, String transactionId, boolean local,
            ArrayList<String> remotes) {
        if (local) {
            TransactionOperationHelper.abort(clientId);
        }
        sendToAll(remotes, ClusterMessageType.ABORT_TX, sessionId, transactionId, ClusterMessageType.ABORT_TX_ACK,
                null);
    }

    private void finishEdge(UUID clientId, boolean local) {
        if (!local) {
            clientTracker.clearActiveTransaction(clientId);
        }
        clientTracker.clearTransactionState(clientId);
    }

    private boolean send(String address, ClusterMessageType type, String sessionId, String transactionId,
            ClusterMessageType expectedAck, List<String> participants) {
        final var message = new ClusterMessage(null, type, clusterConfig.secret(), membershipService.getSelf(), null);
        message.setTxSessionId(sessionId);
        message.setTransactionId(transactionId);
        message.setTxParticipants(participants);
        try {
            final var response = pool.request(NodeAddress.parse(address), message,
                    clusterConfig.replicationAckTimeoutMs());
            return response.getType() == expectedAck;
        } catch (Exception e) {
            logger.warning("2PC " + type + " to " + address + " failed: " + e.getMessage());
            return false;
        }
    }

    private void deleteCoordinatorMarkerQuietly(String transactionId) {
        try {
            Tx2pcLog.deleteCoordinatorMarker(transactionId);
        } catch (Exception e) {
            logger.warning("Failed to delete the 2PC commit marker for " + transactionId + ": " + e.getMessage());
        }
    }
}
