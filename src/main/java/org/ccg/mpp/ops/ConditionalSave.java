package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;

final class ConditionalSave {
    private static final Configuration configuration = Configuration.getInstance();

    private final BulkSaveRequest merged;
    private final OperationResponse answered;

    private ConditionalSave(BulkSaveRequest merged, OperationResponse answered) {
        this.merged = merged;
        this.answered = answered;
    }

    private static ConditionalSave answered(OperationResponse response) {
        return new ConditionalSave(null, ConditionalSaveResponse.answering(response));
    }

    static ConditionalSave prepare(SaveRequest request, String actingUser) throws IOException {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var ownershipError = ClusterWriteHelper.refusalUnderLock(OperationType.SAVE, projectName, collName);
        if (ownershipError != null) {
            return answered(ownershipError);
        }
        final List<JsonObject> documents;
        try {
            documents = mergedMatches(request);
        } catch (ScriptCallableException scriptFailure) {
            return answered(new OperationResponse(OperationType.SAVE, scriptFailure.getMessage(),
                    ScriptOperationHelper.errorCodeFor(scriptFailure.getErrorName())));
        } catch (UpdateRefusedException refused) {
            return answered(refused.response());
        } catch (AggregateLimitException limit) {
            return answered(new OperationResponse(OperationType.SAVE, limit.getErrorCode()));
        }
        if (documents.isEmpty()) {
            return answered(SavePatch.unmatched(request));
        }
        final var bulk = SavePatch.bulkSaveOf(request, documents);
        final var schemaError = SchemaValidationHelper.check(bulk);
        if (schemaError != null) {
            return answered(schemaError);
        }
        final var triggerError = BeforeTriggerHelper.beforeBulkSave(bulk, actingUser);
        if (triggerError != null) {
            return answered(triggerError);
        }
        return new ConditionalSave(bulk, null);
    }

    private static List<JsonObject> mergedMatches(SaveRequest request) throws IOException {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var documents = new ArrayList<JsonObject>();
        final var change = DocumentChange.of(request);
        try (var context = PipelineContext.fromConfiguration(null)) {
            final var held = new HeldRows(context);
            final var limit = configuration.intValue(ConfigKey.UPDATE_MAX_MATCHES);
            try (var matches = context.watch(FilterOperatorHelper.processOperator(request.matchCondition(), null,
                    projectName, collName, context))) {
                final var iterator = matches.iterator();
                while (iterator.hasNext()) {
                    final var document = iterator.next();
                    if (documents.size() == limit) {
                        throw new AggregateLimitException(ErrorCode.TOO_MANY_UPDATE_MATCHES);
                    }
                    held.hold(document);
                    documents.add(change.apply(document, context));
                }
            }
        }
        return documents;
    }

    OperationResponse answered() {
        return answered;
    }

    BulkSaveRequest merged() {
        return merged;
    }
}
