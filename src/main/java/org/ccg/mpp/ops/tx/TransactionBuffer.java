package org.ccg.mpp.ops.tx;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cluster.HybridClock;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.BulkBeforeTriggers;
import org.ccg.mpp.ops.CollectionReadinessGuard;
import org.ccg.mpp.ops.DocumentSizeGuard;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.InsertOnlyGuard;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProjectDataQuota;
import org.ccg.mpp.ops.SchemaValidationHelper;
import org.ccg.mpp.ops.UniqueGuard;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.DeleteResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveResponse;

public final class TransactionBuffer {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private static final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final HybridClock hybridClock = IocContainer.get(HybridClock.class);
    private static final TransactionBudget transactionBudget = IocContainer.get(TransactionBudget.class);
    private static final String DELETED_DOCUMENT_FIELD = "deletedDocument";

    private TransactionBuffer() {
    }

    public static void bufferTriggerRunConsume(Transaction transaction, String runId) {
        final var payload = new JsonObject();
        payload.addProperty(AdminTransactionEntry.TRIGGER_RUN_ID_FIELD, runId);
        bufferOperation(transaction, AdminTransactionEntry.OP_TYPE_DELETE_TRIGGER_RUN, "", "", payload, List.of(),
                List.of(), 0L);
    }

    public static OperationResponse bufferSave(SaveRequest request, Transaction transaction, Runnable onLockTimeout) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        return OperationResponse.respondOrError(OperationType.SAVE, ErrorCode.ERROR_PROCESSING_TRANSACTION, () -> {
            final var lockResult = lockedRefusal(transaction, OperationType.SAVE, projectName, collName, 1,
                    onLockTimeout);
            if (lockResult != null) {
                return lockResult;
            }
            final var schemaError = SchemaValidationHelper.check(request);
            if (schemaError != null) {
                return schemaError;
            }
            final var object = request.getDocument();
            final var id = TransactionWrites.ensureId(object, request.get_id());
            final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
            final var insert = !TransactionWrites.isVisible(transaction, collIdentifier,
                    cache.getPkIndexAndLoadIfNecessary(projectName, collName), id);
            if (!insert && request.isFailOnUpdate()) {
                return new OperationResponse(OperationType.SAVE, ErrorCode.DOCUMENT_ALREADY_EXISTS);
            }
            final var outcome = TransactionWrites.runBeforeTriggers(projectName, collName,
                    insert ? EventType.CREATED : EventType.UPDATED,
                    clientTracker.getAuthenticatedUsername(transaction.getClientId()), object, id, OperationType.SAVE,
                    SchemaValidationHelper.budgetFor(request));
            if (outcome.isRejected()) {
                return outcome.rejection();
            }
            final var effective = outcome.document();
            final var entry = DbEntry.fromJsonObject(projectName, collName, effective);
            final var sizeError = DocumentSizeGuard.check(entry, OperationType.SAVE);
            if (sizeError != null) {
                return sizeError;
            }
            final var quotaError = ProjectDataQuota.check(projectName, OperationType.SAVE);
            if (quotaError != null) {
                return quotaError;
            }
            final var duplicate = UniqueGuard.check(OperationType.SAVE, projectName, collName, List.of(effective),
                    transaction.overlayFor(collIdentifier));
            if (duplicate != null) {
                return duplicate;
            }
            final long bytes = entry.byteSize();
            final var sizeRefusal = sizeRefusal(transaction, OperationType.SAVE, 1, bytes);
            if (sizeRefusal != null) {
                return sizeRefusal;
            }
            final var version = hybridClock.next();
            final var seq = bufferOperation(transaction, AdminTransactionEntry.OP_TYPE_SAVE, projectName, collName,
                    effective, insert ? List.of(id) : List.of(), List.of(version), bytes);
            if (insert) {
                transaction.recordInserts(seq, List.of(id));
            }
            transaction.recordSave(collIdentifier, id, effective, version);
            return new SaveResponse("Document saved successfully", id, insert);
        });
    }

    public static OperationResponse bufferBulkSave(BulkSaveRequest request, Transaction transaction,
            Runnable onLockTimeout) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var ops = request.getDocuments().size();
        return OperationResponse.respondOrError(OperationType.BULK_SAVE, ErrorCode.ERROR_PROCESSING_TRANSACTION, () -> {
            final var lockResult = lockedRefusal(transaction, OperationType.BULK_SAVE, projectName, collName, ops,
                    onLockTimeout);
            if (lockResult != null) {
                return lockResult;
            }
            final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
            final var primaryKeyIndex = cache.getPkIndexAndLoadIfNecessary(projectName, collName);
            final var requestRefusal = bulkRequestRefusal(request, transaction, collIdentifier, primaryKeyIndex);
            if (requestRefusal != null) {
                return requestRefusal;
            }
            final var array = new JsonArray();
            final var inserted = new ArrayList<String>();
            final var updated = new ArrayList<String>();
            final var overlayUpdates = new LinkedHashMap<String, JsonObject>();
            var bulkBytes = 0L;
            try (var triggers = BulkBeforeTriggers.open(projectName, collName,
                    clientTracker.getAuthenticatedUsername(transaction.getClientId()),
                    SchemaValidationHelper.budgetFor(request))) {
                for (final var object : request.getDocuments()) {
                    final var id = object.get(Globals.PK_FIELD).asJsonString().getValue();
                    final var isUpdate = TransactionWrites.isVisible(transaction, collIdentifier, primaryKeyIndex, id);
                    final var outcome = triggers.apply(isUpdate, object, id, OperationType.BULK_SAVE);
                    if (outcome.isRejected()) {
                        return outcome.rejection();
                    }
                    final var effective = outcome.document();
                    final var entry = DbEntry.fromJsonObject(projectName, collName, effective);
                    final var sizeError = DocumentSizeGuard.check(entry, OperationType.BULK_SAVE);
                    if (sizeError != null) {
                        return sizeError;
                    }
                    bulkBytes += entry.byteSize();
                    array.add(effective);
                    (isUpdate ? updated : inserted).add(id);
                    overlayUpdates.put(id, effective);
                }
            }
            final var refusal = bulkRefusal(transaction, request, overlayUpdates, bulkBytes);
            if (refusal != null) {
                return refusal;
            }
            final var payload = new JsonObject();
            payload.add(AdminTransactionEntry.DOCUMENTS_FIELD, array);
            final var versions = new ArrayList<Long>();
            for (var i = 0; i < overlayUpdates.size(); i++) {
                versions.add(hybridClock.next());
            }
            final var seq = bufferOperation(transaction, AdminTransactionEntry.OP_TYPE_BULK_SAVE, projectName, collName,
                    payload, inserted, versions, bulkBytes);
            final var nextVersion = versions.iterator();
            overlayUpdates
                    .forEach((id, saved) -> transaction.recordSave(collIdentifier, id, saved, nextVersion.next()));
            transaction.recordInserts(seq, inserted);
            return new BulkSaveResponse("Documents saved successfully", inserted, updated);
        });
    }

    public static OperationResponse bufferDelete(DeleteRequest request, Transaction transaction,
            Runnable onLockTimeout) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var id = request.get_id();
        return OperationResponse.respondOrError(OperationType.DELETE, ErrorCode.ERROR_PROCESSING_TRANSACTION, () -> {
            final var lockResult = lockedRefusal(transaction, OperationType.DELETE, projectName, collName, 1,
                    onLockTimeout);
            if (lockResult != null) {
                return lockResult;
            }
            final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
            final var primaryKeyIndex = cache.getPkIndexAndLoadIfNecessary(projectName, collName);
            if (!TransactionWrites.isVisible(transaction, collIdentifier, primaryKeyIndex, id)) {
                return new OperationResponse(OperationType.DELETE, "Document with id " + id + " not found",
                        ErrorCode.DOCUMENT_NOT_FOUND);
            }
            final var triggerError = TransactionWrites.runDeleteBeforeTriggers(transaction, collIdentifier, projectName,
                    collName, id);
            if (triggerError != null) {
                return triggerError;
            }
            final var payload = deletePayload(transaction, collIdentifier, projectName, collName, id);
            final var bytes = byteSizeOf(projectName, collName, payload);
            final var sizeRefusal = sizeRefusal(transaction, OperationType.DELETE, 1, bytes);
            if (sizeRefusal != null) {
                return sizeRefusal;
            }
            bufferPreparedDelete(transaction, projectName, collName, collIdentifier, id, payload, bytes);
            return new DeleteResponse("Document with id " + id + " deleted successfully");
        });
    }

    static JsonObject deletePayload(Transaction transaction, String collIdentifier, String projectName, String collName,
            String id) {
        final var payload = new JsonObject();
        payload.addProperty(Globals.PK_FIELD, id);
        final var deletedDocument = TransactionWrites.documentForDeletedTrigger(transaction, collIdentifier,
                projectName, collName, id);
        if (deletedDocument != null) {
            payload.add(DELETED_DOCUMENT_FIELD, deletedDocument);
        }
        return payload;
    }

    static void bufferPreparedDelete(Transaction transaction, String projectName, String collName,
            String collIdentifier, String id, JsonObject payload, long bytes) {
        final var version = hybridClock.next();
        bufferOperation(transaction, AdminTransactionEntry.OP_TYPE_DELETE, projectName, collName, payload, List.of(),
                List.of(version), bytes);
        transaction.recordDelete(collIdentifier, id, version);
    }

    private static long bufferOperation(Transaction transaction, String opType, String projectName, String collName,
            JsonObject payload, List<String> insertedIds, List<Long> versions, long bytes) {
        final var seq = transaction.nextSeq();
        final var opEntry = new AdminTransactionEntry(transaction.getTransactionId().toString(),
                transaction.getClientId().toString(), seq, opType, projectName, collName, payload);
        opEntry.setTriggerContext(insertedIds, clientTracker.getAuthenticatedUsername(transaction.getClientId()),
                transaction.getTriggerDepth());
        opEntry.setVersions(versions);
        transaction.addPendingOp(opEntry);
        transaction.accountBuffered(versions.size(), bytes);
        return seq;
    }

    static long byteSizeOf(String projectName, String collName, JsonObject document) {
        return DbEntry.fromJsonObject(projectName, collName, document).byteSize();
    }

    private static OperationResponse bulkRefusal(Transaction transaction, BulkSaveRequest request,
            Map<String, JsonObject> documents, long bytes) throws IOException {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var quotaError = ProjectDataQuota.check(projectName, OperationType.BULK_SAVE);
        if (quotaError != null) {
            return quotaError;
        }
        final var duplicate = UniqueGuard.check(OperationType.BULK_SAVE, projectName, collName,
                List.copyOf(documents.values()),
                transaction.overlayFor(Cache.getCollectionIdentifier(projectName, collName)));
        return duplicate != null
                ? duplicate
                : sizeRefusal(transaction, OperationType.BULK_SAVE, documents.size(), bytes);
    }

    static OperationResponse sizeRefusal(Transaction transaction, OperationType type, int ops, long bytes) {
        if (exceedsLimits(transaction, ops, bytes)) {
            return new OperationResponse(type, ErrorCode.TRANSACTION_TOO_LARGE);
        }
        if (!transactionBudget.tryReserveFor(transaction, bytes)) {
            return new OperationResponse(type, ErrorCode.TRANSACTION_BUDGET_EXHAUSTED);
        }
        return null;
    }

    private static boolean exceedsLimits(Transaction transaction, int ops, long bytes) {
        return transaction.wouldExceed(ops, bytes, configuration.intValue(ConfigKey.TRANSACTION_MAX_OPERATIONS),
                configuration.sizeValue(ConfigKey.TRANSACTION_MAX_BYTES));
    }

    private static OperationResponse bulkRequestRefusal(BulkSaveRequest request, Transaction transaction,
            String collIdentifier, List<PkIndexEntry> primaryKeyIndex) {
        final var schemaError = SchemaValidationHelper.check(request);
        if (schemaError != null) {
            return schemaError;
        }
        final var duplicateError = validateBulkObjects(request);
        if (duplicateError != null) {
            return duplicateError;
        }
        return existingIdsRefusal(request, transaction, collIdentifier, primaryKeyIndex);
    }

    private static OperationResponse existingIdsRefusal(BulkSaveRequest request, Transaction transaction,
            String collIdentifier, List<PkIndexEntry> primaryKeyIndex) {
        if (!request.isFailOnUpdate()) {
            return null;
        }
        return InsertOnlyGuard.bulkRefusal(request.getDocuments().stream()
                .map(object -> object.get(Globals.PK_FIELD).asJsonString().getValue())
                .filter(id -> TransactionWrites.isVisible(transaction, collIdentifier, primaryKeyIndex, id)).toList());
    }

    private static OperationResponse validateBulkObjects(BulkSaveRequest request) {
        final var seenIds = new HashSet<String>();
        for (final var object : request.getDocuments()) {
            final var id = TransactionWrites.ensureId(object, null);
            if (!seenIds.add(id)) {
                return new OperationResponse(OperationType.BULK_SAVE, "Duplicate _id in bulk save request: " + id,
                        ErrorCode.DUPLICATE_ID);
            }
        }
        return null;
    }

    static OperationResponse lockedRefusal(Transaction transaction, OperationType type, String projectName,
            String collName, int ops, Runnable onTimeout) throws InterruptedException {
        if (exceedsLimits(transaction, ops, 0L)) {
            return new OperationResponse(type, ErrorCode.TRANSACTION_TOO_LARGE);
        }
        final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        if (!transaction.holdsLock(collIdentifier)) {
            final var notRegistered = CollectionReadinessGuard.precheck(type, projectName, collName);
            if (notRegistered != null) {
                return notRegistered;
            }
            if (!locks.tryLockWrite(projectName, collName, configuration.getTransactionLockTimeoutMs())) {
                onTimeout.run();
                return new OperationResponse(type, ErrorCode.TRANSACTION_LOCK_TIMEOUT);
            }
            transaction.addHeldLock(collIdentifier);
        }
        return CollectionReadinessGuard.check(type, projectName, collName);
    }
}
