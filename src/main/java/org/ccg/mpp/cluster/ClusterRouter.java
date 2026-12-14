package org.ccg.mpp.cluster;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.ownership.OwnershipManager;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.AggregationOperationHelper;
import org.ccg.mpp.ops.ClusterAdminHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.debug.DebugOperationHelper;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.DebugRunRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.resource.SecretForwarding;
import org.ccg.mpp.ops.resp.OperationResponse;

public class ClusterRouter {
    public static final String LOCAL_HOLDER = "local";
    private static final Set<OperationType> ROUTABLE = Set.of(OperationType.SAVE, OperationType.BULK_SAVE,
            OperationType.DELETE, OperationType.FIND_BY_ID, OperationType.AGGREGATE);
    private static final Set<OperationType> READS = Set.of(OperationType.FIND_BY_ID, OperationType.AGGREGATE);
    private static final Set<OperationType> WRITES = Set.of(OperationType.SAVE, OperationType.BULK_SAVE,
            OperationType.DELETE);
    private static final Set<OperationType> SCRIPT_OPS = Set.of(OperationType.RUN_SCRIPT, OperationType.CALL_PROCEDURE);
    private static final Set<OperationType> FILE_READS = Set.of(OperationType.READ_FILE, OperationType.STAT_FILE,
            OperationType.LIST_FILES);
    private static final Set<OperationType> FILE_WRITES = Set.of(OperationType.WRITE_FILE, OperationType.DELETE_FILE,
            OperationType.MOVE_FILE, OperationType.MAKE_DIRECTORY);
    private final Logger logger = Logger.logFor(ClusterRouter.class);
    private final ClusterConfig clusterConfig = IocContainer.get(ClusterConfig.class);
    private final OwnershipManager ownershipManager = IocContainer.get(OwnershipManager.class);
    private final PeerConnectionPool pool = IocContainer.get(PeerConnectionPool.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final Tx2pcCoordinator tx2pcCoordinator = IocContainer.get(Tx2pcCoordinator.class);
    private final ScriptPlacement scriptPlacement = IocContainer.get(ScriptPlacement.class);
    private final Configuration configuration = Configuration.getInstance();
    private final EJson eJson = IocContainer.get(EJson.class);

    public String forward(OperationRequest request, String rawJson, boolean transactionActive, String actingUser,
            UUID clientId) {
        if (!clusterConfig.isEnabled()) {
            return null;
        }
        final var type = request.getType();
        if (transactionActive) {
            return routeActiveTransaction(request, rawJson, type, actingUser, clientId);
        }
        if (ClusterAdminHelper.isCoordinatedAdminOp(type)) {
            return forwardAdmin(request, rawJson, actingUser);
        }
        if (SCRIPT_OPS.contains(type)) {
            return forwardScript(type, request.getProjectName(), rawJson, actingUser);
        }
        if (request instanceof DebugRunRequest) {
            return DebugOperationHelper.forwardIfRemote(request, rawJson, clientId, actingUser);
        }
        if (FILE_READS.contains(type) || FILE_WRITES.contains(type)) {
            return forwardFileOperation(request, rawJson, actingUser);
        }
        if (!ROUTABLE.contains(type)) {
            return null;
        }
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        if (Globals.ADMIN_PROJECT_NAME.equals(projectName) || ownershipManager.isOwner(projectName, collName)) {
            return null;
        }
        final var ownerAddress = ownershipManager.ownerAddress(projectName, collName);
        if (ownerAddress == null) {
            return null;
        }
        return forwardToOwner(type, rawJson, ownerAddress, actingUser);
    }

    public boolean ownsProjectFiles(String projectName) {
        return ownershipManager.isOwner(projectName, Globals.FILES_LOCK_NAME);
    }

    private String forwardFileOperation(OperationRequest request, String rawJson, String actingUser) {
        final var projectName = request.getProjectName();
        if (ownershipManager.isOwner(projectName, Globals.FILES_LOCK_NAME)) {
            return null;
        }
        final var ownerAddress = ownershipManager.ownerAddress(projectName, Globals.FILES_LOCK_NAME);
        return ownerAddress == null
                ? null
                : forwardToOwner(request.getType(), rawJson, ownerAddress, actingUser,
                        2 * clusterConfig.replicationAckTimeoutMs());
    }

    private String routeActiveTransaction(OperationRequest request, String rawJson, OperationType type,
            String actingUser, UUID clientId) {
        if (type == OperationType.COMMIT_TRANSACTION) {
            return routeCommit(rawJson, actingUser, clientId);
        }
        if (type == OperationType.ROLLBACK_TRANSACTION) {
            return routeRollback(rawJson, actingUser, clientId);
        }
        if (WRITES.contains(type)) {
            return routeTransactionWrite(request, rawJson, type, actingUser, clientId);
        }
        if (READS.contains(type)) {
            return routeTransactionRead(request, rawJson, type, actingUser, clientId);
        }
        return null;
    }

    private String routeTransactionWrite(OperationRequest request, String rawJson, OperationType type,
            String actingUser, UUID clientId) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var collectionId = Cache.getCollectionIdentifier(projectName, collName);
        if (Globals.ADMIN_PROJECT_NAME.equals(projectName) || ownershipManager.isOwner(projectName, collName)) {
            return bufferLocally(clientId, collectionId);
        }
        final var ownerAddress = ownershipManager.ownerAddress(projectName, collName);
        if (ownerAddress == null) {
            return bufferLocally(clientId, collectionId);
        }
        final var continuation = clientTracker.transactionParticipants(clientId).contains(ownerAddress);
        clientTracker.addTransactionParticipant(clientId, ownerAddress);
        clientTracker.recordTransactionWrite(clientId, collectionId, ownerAddress);
        return forwardTx(rawJson, ownerAddress, type, actingUser, clientId, continuation);
    }

    private String bufferLocally(UUID clientId, String collectionId) {
        clientTracker.markLocalSlice(clientId);
        clientTracker.recordTransactionWrite(clientId, collectionId, LOCAL_HOLDER);
        return null;
    }

    private String routeTransactionRead(OperationRequest request, String rawJson, OperationType type, String actingUser,
            UUID clientId) {
        final var holders = clientTracker.transactionWriteHolders(clientId, touchedCollections(request));
        if (holders.size() > 1) {
            return eJson.toJson(new OperationResponse(type, ErrorCode.TRANSACTION_READ_SPANS_NODES));
        }
        if (holders.size() == 1) {
            final var holder = holders.iterator().next();
            return LOCAL_HOLDER.equals(holder) ? null : forwardTx(rawJson, holder, type, actingUser, clientId, true);
        }
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        if (Globals.ADMIN_PROJECT_NAME.equals(projectName) || ownershipManager.isOwner(projectName, collName)) {
            return null;
        }
        final var ownerAddress = ownershipManager.ownerAddress(projectName, collName);
        if (ownerAddress != null && clientTracker.transactionParticipants(clientId).contains(ownerAddress)) {
            return forwardTx(rawJson, ownerAddress, type, actingUser, clientId, true);
        }
        return null;
    }

    private static List<String> touchedCollections(OperationRequest request) {
        if (request instanceof AggregateRequest aggregateRequest) {
            return AggregationOperationHelper.aggregateLockSet(aggregateRequest);
        }
        return List.of(Cache.getCollectionIdentifier(request.getProjectName(), request.getCollectionName()));
    }

    private String routeCommit(String rawJson, String actingUser, UUID clientId) {
        final var remotes = clientTracker.transactionParticipants(clientId);
        if (remotes.isEmpty()) {
            return null;
        }
        if (!clientTracker.hasLocalSlice(clientId) && remotes.size() == 1) {
            return finishSoleRemoteSlice(rawJson, remotes.iterator().next(), OperationType.COMMIT_TRANSACTION,
                    actingUser, clientId);
        }
        return eJson.toJson(tx2pcCoordinator.commit(clientId));
    }

    private String routeRollback(String rawJson, String actingUser, UUID clientId) {
        final var remotes = clientTracker.transactionParticipants(clientId);
        if (remotes.isEmpty()) {
            return null;
        }
        if (!clientTracker.hasLocalSlice(clientId) && remotes.size() == 1) {
            return finishSoleRemoteSlice(rawJson, remotes.iterator().next(), OperationType.ROLLBACK_TRANSACTION,
                    actingUser, clientId);
        }
        return eJson.toJson(tx2pcCoordinator.rollback(clientId));
    }

    private String finishSoleRemoteSlice(String rawJson, String owner, OperationType type, String actingUser,
            UUID clientId) {
        final var response = forwardTx(rawJson, owner, type, actingUser, clientId, true);
        if (ownerStillHoldsTheSlice(response)) {
            clientTracker.markRemoteSliceFenced(clientId);
        } else {
            clientTracker.clearActiveTransaction(clientId);
            clientTracker.clearTransactionState(clientId);
        }
        return response;
    }

    private boolean ownerStillHoldsTheSlice(String response) {
        final String errorCode;
        try {
            errorCode = eJson.fromJson(response, OperationResponse.class).getErrorCode();
        } catch (RuntimeException e) {
            logger.warning("Could not read the owner's answer to a transaction commit or rollback; keeping the "
                    + "transaction open so it can be re-sent: " + e.getMessage());
            return true;
        }
        return ErrorCode.TRANSACTION_HALF_APPLIED.getCode().equals(errorCode)
                || ErrorCode.TRANSACTION_INDETERMINATE.getCode().equals(errorCode);
    }

    public boolean teardownTransaction(UUID clientId) {
        if (!clusterConfig.isEnabled() || clientTracker.transactionParticipants(clientId).isEmpty()) {
            return false;
        }
        tx2pcCoordinator.rollback(clientId);
        return true;
    }

    private String forwardTx(String rawJson, String ownerAddress, OperationType type, String actingUser, UUID clientId,
            boolean continuation) {
        final var message = PeerRequest.message(ClusterMessageType.FORWARD_TX_REQUEST);
        message.setForwardBody(rawJson);
        message.setTxContinuation(continuation);
        message.setActingUser(actingUser);
        message.setTxSessionId(clientId.toString());
        final var transaction = clientTracker.getActiveTransaction(clientId);
        if (transaction != null) {
            message.setTxId(transaction.getTransactionId().toString());
        }
        try {
            final var response = pool.request(NodeAddress.parse(ownerAddress), message,
                    clusterConfig.replicationAckTimeoutMs());
            if (response.getType() == ClusterMessageType.FORWARD_RESPONSE) {
                return response.getForwardBody();
            }
            logger.warning(
                    "Owner " + ownerAddress + " rejected a forwarded transaction op: " + response.getErrorMessage());
            return eJson.toJson(new OperationResponse(type, outcomeUnknownFor(type)));
        } catch (PeerUnreachableException e) {
            logger.warning(
                    "Could not reach owner " + ownerAddress + " for a forwarded transaction op: " + e.getMessage());
            return eJson.toJson(new OperationResponse(type, ErrorCode.OWNER_UNREACHABLE));
        } catch (Exception e) {
            logger.warning("Failed to forward transaction op to owner " + ownerAddress + ": " + e.getMessage());
            return eJson.toJson(new OperationResponse(type, outcomeUnknownFor(type)));
        }
    }

    private String forwardAdmin(OperationRequest request, String rawJson, String actingUser) {
        if (ownershipManager.isAdminCoordinator()) {
            return null;
        }
        final var type = request.getType();
        final var coordinatorAddress = ownershipManager.adminCoordinatorAddress();
        if (coordinatorAddress == null) {
            return eJson.toJson(new OperationResponse(type, ErrorCode.ADMIN_COORDINATOR_UNAVAILABLE));
        }
        final var secret = SecretForwarding.sealBeforeForwarding(request, rawJson);
        if (secret.refusal() != null) {
            return eJson.toJson(secret.refusal());
        }
        final var message = forwardMessage(secret.forwardBody(), actingUser);
        message.setSealedSecret(secret.sealed());
        return forwardToOwner(type, message, coordinatorAddress, clusterConfig.replicationAckTimeoutMs());
    }

    // Falling back to local execution is only correct when the target provably never got the request: any
    // other failure may leave it still running, and a script writes, so a second run is silent corruption.
    private String forwardScript(OperationType type, String projectName, String rawJson, String actingUser) {
        final var target = scriptPlacement.choose(projectName);
        if (target == null) {
            return null;
        }
        final var message = PeerRequest.message(ClusterMessageType.FORWARD_REQUEST);
        message.setForwardBody(rawJson);
        message.setActingUser(actingUser);
        // The whole script budget, not replicationAckTimeoutMs: that is sized for a single write ack and
        // would report the target unreachable while it is still running the script.
        final var timeout = configuration.getScriptTimeoutMs() + clusterConfig.replicationAckTimeoutMs();
        try {
            final var response = pool.request(target.address(), message, timeout);
            if (response.getType() == ClusterMessageType.FORWARD_RESPONSE) {
                scriptPlacement.recordForward();
                return response.getForwardBody();
            }
            return outcomeUnknown(type, target, "answered " + response.getErrorMessage());
        } catch (PeerUnreachableException e) {
            logger.warning("Could not reach " + target.address() + " to place a script, running it locally: "
                    + e.getMessage());
            scriptPlacement.recordFallback();
            return null;
        } catch (Exception e) {
            return outcomeUnknown(type, target, "did not answer: " + e.getMessage());
        }
    }

    private String outcomeUnknown(OperationType type, NodeInfo target, String detail) {
        logger.warning("Script placed on " + target.address() + " " + detail
                + "; not running it here, because it may already have run there");
        scriptPlacement.recordOutcomeUnknown();
        return eJson.toJson(new OperationResponse(type, ErrorCode.SCRIPT_OUTCOME_UNKNOWN));
    }

    private static ErrorCode outcomeUnknownFor(OperationType type) {
        if (type == OperationType.COMMIT_TRANSACTION) {
            return ErrorCode.TRANSACTION_INDETERMINATE;
        }
        return WRITES.contains(type) || FILE_WRITES.contains(type)
                ? ErrorCode.WRITE_OUTCOME_UNKNOWN
                : ErrorCode.OWNER_UNREACHABLE;
    }

    private String forwardToOwner(OperationType type, String rawJson, String ownerAddress, String actingUser) {
        return forwardToOwner(type, rawJson, ownerAddress, actingUser, clusterConfig.replicationAckTimeoutMs());
    }

    private String forwardToOwner(OperationType type, String rawJson, String ownerAddress, String actingUser,
            long timeoutMillis) {
        return forwardToOwner(type, forwardMessage(rawJson, actingUser), ownerAddress, timeoutMillis);
    }

    private static ClusterMessage forwardMessage(String rawJson, String actingUser) {
        final var message = PeerRequest.message(ClusterMessageType.FORWARD_REQUEST);
        message.setForwardBody(rawJson);
        message.setActingUser(actingUser);
        return message;
    }

    private String forwardToOwner(OperationType type, ClusterMessage message, String ownerAddress, long timeoutMillis) {
        try {
            final var response = pool.request(NodeAddress.parse(ownerAddress), message, timeoutMillis);
            if (response.getType() == ClusterMessageType.FORWARD_RESPONSE) {
                return response.getForwardBody();
            }
            logger.warning("Owner " + ownerAddress + " rejected a forwarded request: " + response.getErrorMessage());
            return eJson.toJson(new OperationResponse(type, outcomeUnknownFor(type)));
        } catch (PeerUnreachableException e) {
            if ((READS.contains(type) || FILE_READS.contains(type)) && clusterConfig.readFallbackToLocal()) {
                return null;
            }
            logger.warning("Could not reach owner " + ownerAddress + ": " + e.getMessage());
            return eJson.toJson(new OperationResponse(type, ErrorCode.OWNER_UNREACHABLE));
        } catch (Exception e) {
            logger.warning("Owner " + ownerAddress + " did not answer a forwarded request: " + e.getMessage());
            final var code = READS.contains(type) || FILE_READS.contains(type)
                    ? ErrorCode.OWNER_UNREACHABLE
                    : ErrorCode.WRITE_OUTCOME_UNKNOWN;
            return eJson.toJson(new OperationResponse(type, code));
        }
    }
}
