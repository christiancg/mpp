package org.ccg.mpp.simplejs.host;

import java.util.List;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ex.InvalidRequestException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ResultHasher;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.CommitTransactionRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.ListCollectionsRequest;
import org.ccg.mpp.ops.req.ListProjectsRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.RollbackTransactionRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.StartTransactionRequest;
import org.ccg.mpp.ops.resp.AggregateResponse;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.ConditionalDeleteResponse;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.ListCollectionsResponse;
import org.ccg.mpp.ops.resp.ListProjectsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveResponse;
import org.ccg.mpp.ops.tx.SliceStateMachine;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;

public final class EnforcingProjectAccess implements ProjectAccess, ScriptSession {
    private final Cache cache = IocContainer.get(Cache.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final EJson eJson = IocContainer.get(EJson.class);

    private final ScriptRequestDispatch requests;
    private EnforcingFileAccess files;
    private UUID sessionClientId;
    private Thread sessionThread;
    private volatile boolean lastCommitFenced;
    private volatile boolean transactionsRefused;

    public EnforcingProjectAccess(String username, UUID clientId) {
        this(username, clientId, null);
    }

    public EnforcingProjectAccess(String username, UUID clientId, String scopedProject) {
        this(username, clientId, scopedProject, 0);
    }

    public EnforcingProjectAccess(String username, UUID clientId, String scopedProject, int triggerDepth) {
        this.requests = new ScriptRequestDispatch(username, clientId, scopedProject, triggerDepth, this);
    }

    public EnforcingProjectAccess withoutTransactions() {
        transactionsRefused = true;
        return this;
    }

    public FileAccess files() {
        if (requests.scopedProject() == null) {
            return null;
        }
        if (files == null) {
            files = new EnforcingFileAccess(requests);
        }
        return files;
    }

    public long operationCount() {
        return requests.operationCount();
    }

    @Override
    public String scopedProject() {
        return requests.scopedProject();
    }

    @Override
    public boolean mayReadProcedureSource() {
        final var scopedProject = requests.scopedProject();
        return scopedProject != null && AuthorizationChecker
                .mayReadProcedureSource(cache.getAdminUserEntry(requests.username()), scopedProject);
    }

    @Override
    public JsonObject findById(String projectName, String collName, String id) {
        final var request = new FindByIdRequest(projectName, collName);
        request.set_id(id);
        final var response = dispatch(request);
        if (response instanceof FindByIdResponse findByIdResponse) {
            return findByIdResponse.getDocument();
        }
        if (isNotFound(response)) {
            return null;
        }
        throw jsError(response.getMessage());
    }

    private static boolean isNotFound(OperationResponse response) {
        return ErrorCode.DOCUMENT_NOT_FOUND.getCode().equals(response.getErrorCode());
    }

    @Override
    public List<JsonObject> aggregate(String projectName, String collName, JsonArray pipeline) {
        final var rawJson = aggregateMessage(projectName, collName, pipeline);
        final var response = dispatch(parsedRequest(rawJson), rawJson);
        if (response instanceof AggregateResponse aggregateResponse) {
            return aggregateResponse.getResults();
        }
        if (ErrorCode.NO_RESULTS.getCode().equals(response.getErrorCode())) {
            return List.of();
        }
        throw jsError(response.getMessage());
    }

    private OperationRequest parsedRequest(String rawJson) {
        try {
            return RequestParser.parseRequest(rawJson);
        } catch (InvalidRequestException unparseable) {
            throw jsError(unparseable.getMessage());
        }
    }

    @Override
    public boolean ordersResults(String projectName, String collName, JsonArray pipeline) {
        try {
            return !(RequestParser
                    .parseRequest(aggregateMessage(projectName, collName, pipeline)) instanceof AggregateRequest parsed)
                    || ResultHasher.ordersResults(parsed.getPipeline());
        } catch (RuntimeException unparseable) {
            return true;
        }
    }

    @Override
    public int firstUnorderedCut(String projectName, String collName, JsonArray pipeline) {
        try {
            return RequestParser
                    .parseRequest(aggregateMessage(projectName, collName, pipeline)) instanceof AggregateRequest parsed
                            ? ResultHasher.firstUnorderedCut(parsed.getPipeline())
                            : -1;
        } catch (RuntimeException unparseable) {
            return -1;
        }
    }

    private String aggregateMessage(String projectName, String collName, JsonArray pipeline) {
        final var message = new JsonObject();
        message.add("type", new JsonString("AGGREGATE"));
        message.add("project", new JsonString(projectName));
        message.add("collection", new JsonString(collName));
        message.add("pipeline", pipeline);
        return eJson.toJson(message);
    }

    @Override
    public JsonObject save(String projectName, String collName, JsonObject document) {
        return saveDocument(projectName, collName, document, false);
    }

    @Override
    public JsonObject insert(String projectName, String collName, JsonObject document) {
        return saveDocument(projectName, collName, document, true);
    }

    private JsonObject saveDocument(String projectName, String collName, JsonObject document, boolean failOnUpdate) {
        final var request = new SaveRequest(projectName, collName);
        request.setDocument(document);
        request.setFailOnUpdate(failOnUpdate);
        if (document.get(Globals.PK_FIELD) instanceof JsonString objectId) {
            request.set_id(objectId.getValue());
        }
        final var response = dispatch(request);
        if (response instanceof SaveResponse saveResponse) {
            return findById(projectName, collName, saveResponse.get_id());
        }
        throw jsError(response.getMessage());
    }

    @Override
    public BulkSaveOutcome bulkSave(String projectName, String collName, List<JsonObject> documents) {
        return saveDocuments(projectName, collName, documents, false);
    }

    @Override
    public BulkSaveOutcome bulkInsert(String projectName, String collName, List<JsonObject> documents) {
        return saveDocuments(projectName, collName, documents, true);
    }

    private BulkSaveOutcome saveDocuments(String projectName, String collName, List<JsonObject> documents,
            boolean failOnUpdate) {
        final var request = new BulkSaveRequest(projectName, collName);
        request.setDocuments(documents);
        request.setFailOnUpdate(failOnUpdate);
        final var response = dispatch(request);
        if (response instanceof BulkSaveResponse bulkSaveResponse) {
            return new BulkSaveOutcome(bulkSaveResponse.getInsertedIds(), bulkSaveResponse.getUpdatedIds());
        }
        throw jsError(response.getMessage());
    }

    @Override
    public void delete(String projectName, String collName, String id) {
        final var request = new DeleteRequest(projectName, collName);
        request.set_id(id);
        final var response = dispatch(request);
        if (response.getStatus() != OperationStatus.OK && !isNotFound(response)) {
            throw jsError(response.getMessage());
        }
    }

    @Override
    public long deleteWhere(String projectName, String collName, JsonObject condition) {
        final var message = new JsonObject();
        message.add("type", new JsonString("DELETE"));
        message.add("project", new JsonString(projectName));
        message.add("collection", new JsonString(collName));
        message.add("condition", condition);
        final var response = dispatchMessage(message);
        if (response instanceof ConditionalDeleteResponse conditionalDeleteResponse) {
            return conditionalDeleteResponse.getDeletedCount();
        }
        throw jsError(response.getMessage());
    }

    @Override
    public long updateWhere(String projectName, String collName, JsonObject condition, JsonObject fields) {
        final var message = saveMessage(projectName, collName);
        message.add("condition", condition);
        message.add("document", fields);
        return updatedCount(dispatchMessage(message));
    }

    @Override
    public long update(String projectName, String collName, JsonObject condition, JsonObject changes) {
        final var message = saveMessage(projectName, collName);
        message.add("condition", condition);
        changes.entrySet().forEach(change -> message.add(change.getKey(), change.getValue()));
        return updatedCount(dispatchMessage(message));
    }

    @Override
    public boolean updateById(String projectName, String collName, String id, JsonObject changes) {
        final var message = saveMessage(projectName, collName);
        message.add(Globals.PK_FIELD, new JsonString(id));
        changes.entrySet().forEach(change -> message.add(change.getKey(), change.getValue()));
        final var response = dispatchMessage(message);
        return !isNotFound(response) && updatedCount(response) > 0;
    }

    private static JsonObject saveMessage(String projectName, String collName) {
        final var message = new JsonObject();
        message.add("type", new JsonString("SAVE"));
        message.add("project", new JsonString(projectName));
        message.add("collection", new JsonString(collName));
        return message;
    }

    private OperationResponse dispatchMessage(JsonObject message) {
        message.add(Globals.TRIGGER_DEPTH_FIELD, new JsonNumber(requests.triggerDepth()));
        final var rawJson = eJson.toJson(message);
        return dispatch(parsedRequest(rawJson), rawJson);
    }

    private long updatedCount(OperationResponse response) {
        if (response instanceof ConditionalSaveResponse conditionalSaveResponse) {
            return conditionalSaveResponse.getUpdatedCount();
        }
        throw jsError(response.getMessage());
    }

    @Override
    public List<String> listCollections(String projectName) {
        final var response = dispatch(new ListCollectionsRequest(projectName));
        if (response instanceof ListCollectionsResponse listCollectionsResponse) {
            return listCollectionsResponse.getCollections();
        }
        throw jsError(response.getMessage());
    }

    @Override
    public List<String> listProjects() {
        final var scopedProject = requests.scopedProject();
        if (scopedProject != null) {
            return List.of(scopedProject);
        }
        final var response = dispatch(new ListProjectsRequest());
        if (response instanceof ListProjectsResponse listProjectsResponse) {
            return listProjectsResponse.getProjects();
        }
        throw jsError(response.getMessage());
    }

    @Override
    public void beginTransaction() {
        if (transactionsRefused) {
            throw jsError("db.transaction is not available in a service");
        }
        if (sessionClientId != null) {
            throw jsError("A transaction is already active on this script");
        }
        sessionThread = Thread.currentThread();
        final var clientId = requests.clientId();
        sessionClientId = clientId != null ? clientId : clientTracker.registerForwardedClient(requests.username());
        try {
            requireOk(dispatch(new StartTransactionRequest()));
        } catch (RuntimeException e) {
            clearSession();
            throw e;
        }
    }

    @Override
    public void commitTransaction() {
        finishTransaction(new CommitTransactionRequest());
    }

    @Override
    public void rollbackTransaction() {
        finishTransaction(new RollbackTransactionRequest());
    }

    private void finishTransaction(OperationRequest request) {
        assertSessionThread();
        if (sessionClientId == null) {
            throw jsError("No transaction is active on this script");
        }
        final var transaction = clientTracker.getActiveTransaction(sessionClientId);
        final var transactionId = transaction != null ? transaction.getTransactionId().toString() : null;
        OperationResponse response = null;
        try {
            response = dispatch(request);
        } finally {
            final var fenced = transactionId != null
                    && (SliceStateMachine.isFenced(transactionId) || keptAfterFinishing(response));
            lastCommitFenced = fenced;
            if (response == null && !fenced) {
                TransactionOperationHelper.rollback(sessionClientId);
            }
            clearSession(fenced);
        }
        if (response.getStatus() != OperationStatus.OK
                && !ErrorCode.REPLICATION_TIMEOUT.getCode().equals(response.getErrorCode())) {
            throw jsError(response.getMessage());
        }
    }

    private boolean keptAfterFinishing(OperationResponse response) {
        return response != null && clientTracker.getActiveTransaction(sessionClientId) != null;
    }

    public void bufferTriggerRunConsume(String runId) {
        assertSessionThread();
        final var transaction = clientTracker.getActiveTransaction(sessionClientId);
        if (transaction == null) {
            throw jsError("No transaction is active on this script");
        }
        try {
            TransactionOperationHelper.bufferTriggerRunConsume(transaction, runId);
            clientTracker.markLocalSlice(sessionClientId);
        } catch (Exception e) {
            throw jsError("Could not consume the pending trigger run: " + e.getMessage());
        }
    }

    public boolean hasActiveTransaction() {
        return sessionClientId != null;
    }

    public boolean holdsTransactionLocks() {
        final var transaction = sessionClientId == null ? null : clientTracker.getActiveTransaction(sessionClientId);
        return transaction != null && !transaction.getHeldLocks().isEmpty();
    }

    public boolean transactionBufferedNoWrites() {
        final var transaction = sessionClientId == null ? null : clientTracker.getActiveTransaction(sessionClientId);
        return transaction != null && transaction.getPendingOps().isEmpty() && transaction.getHeldLocks().isEmpty()
                && clientTracker.transactionParticipants(sessionClientId).isEmpty();
    }

    public boolean lastCommitWasFenced() {
        return lastCommitFenced;
    }

    public boolean sawClusterUnavailable() {
        return requests.sawClusterUnavailable();
    }

    private void clearSession() {
        clearSession(false);
    }

    private void clearSession(boolean fenced) {
        if (sessionClientId != null && !fenced) {
            clientTracker.clearTransactionState(sessionClientId);
            if (!sessionClientId.equals(requests.clientId())) {
                clientTracker.removeById(sessionClientId);
            }
        }
        sessionClientId = null;
        sessionThread = null;
    }

    private void requireOk(OperationResponse response) {
        if (response.getStatus() != OperationStatus.OK) {
            throw jsError(response.getMessage());
        }
    }

    @Override
    public UUID sessionClientId() {
        return sessionClientId;
    }

    @Override
    public void assertSessionThread() {
        if (sessionThread != null && sessionThread != Thread.currentThread()) {
            throw jsError("A script transaction may only be used from the thread that started it");
        }
    }

    private OperationResponse dispatch(OperationRequest request) {
        return requests.dispatch(request);
    }

    private OperationResponse dispatch(OperationRequest request, String rawJson) {
        return requests.dispatch(request, rawJson);
    }

    @Override
    public void useIntrinsics(Intrinsics value) {
        requests.useIntrinsics(value);
    }

    private JsThrowException jsError(String message) {
        return requests.jsError(message);
    }
}
