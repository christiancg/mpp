package org.ccg.mpp.ops.tx;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.AggregateLimitException;
import org.ccg.mpp.ops.DocumentChange;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.PipelineContext;
import org.ccg.mpp.ops.SavePatch;
import org.ccg.mpp.ops.ScriptOperationHelper;
import org.ccg.mpp.ops.UpdateRefusedException;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;

public final class ConditionalSaveBuffer {
    private static final Configuration configuration = Configuration.getInstance();

    private ConditionalSaveBuffer() {
    }

    public static OperationResponse buffer(SaveRequest request, Transaction transaction, Runnable onLockTimeout) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        return OperationResponse.respondOrError(OperationType.SAVE, ErrorCode.ERROR_PROCESSING_TRANSACTION, () -> {
            final var lockResult = TransactionBuffer.lockedRefusal(transaction, OperationType.SAVE, projectName,
                    collName, 1, onLockTimeout);
            if (lockResult != null) {
                return lockResult;
            }
            final List<JsonObject> merged;
            try {
                merged = changedMatches(request, transaction);
            } catch (ScriptCallableException scriptFailure) {
                return new OperationResponse(OperationType.SAVE, scriptFailure.getMessage(),
                        ScriptOperationHelper.errorCodeFor(scriptFailure.getErrorName()));
            } catch (UpdateRefusedException refused) {
                return refused.response();
            } catch (AggregateLimitException limit) {
                return new OperationResponse(OperationType.SAVE, limit.getErrorCode());
            }
            if (merged.isEmpty()) {
                return SavePatch.unmatched(request);
            }
            return ConditionalSaveResponse.answering(TransactionBuffer
                    .bufferBulkSave(SavePatch.bulkSaveOf(request, merged), transaction, onLockTimeout));
        });
    }

    private static List<JsonObject> changedMatches(SaveRequest request, Transaction transaction) throws IOException {
        final var matches = ConditionMatches.of(request.getProjectName(), request.getCollectionName(),
                request.matchCondition(), transaction);
        if (matches.size() > configuration.intValue(ConfigKey.UPDATE_MAX_MATCHES)) {
            throw new AggregateLimitException(ErrorCode.TOO_MANY_UPDATE_MATCHES);
        }
        final var change = DocumentChange.of(request);
        final var merged = new ArrayList<JsonObject>(matches.size());
        try (var context = PipelineContext.fromConfiguration(null)) {
            for (final var match : matches) {
                merged.add(change.apply(match, context));
            }
        }
        return merged;
    }
}
