package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.resp.ConditionalDeleteResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;

final class ConditionalDelete {
    private static final Configuration configuration = Configuration.getInstance();

    private final DeleteRequest request;
    private final List<String> ids;
    private final List<DbEntry> captured;
    private final OperationResponse refusal;
    private ClusterWriteHelper.ReservedDelete reserved;

    private ConditionalDelete(DeleteRequest request, List<String> ids, List<DbEntry> captured,
            OperationResponse refusal) {
        this.request = request;
        this.ids = ids;
        this.captured = captured;
        this.refusal = refusal;
    }

    private static ConditionalDelete refused(DeleteRequest request, OperationResponse refusal) {
        return new ConditionalDelete(request, List.of(), List.of(), refusal);
    }

    static ConditionalDelete prepare(DeleteRequest request, String actingUser) throws IOException {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var ownershipError = ClusterWriteHelper.refusalUnderLock(OperationType.DELETE, projectName, collName);
        if (ownershipError != null) {
            return refused(request, ownershipError);
        }
        final var hasBeforeTriggers = BeforeTriggerContext.hasBeforeTriggersFor(projectName, collName,
                EventType.DELETED);
        final var triggered = TriggerHelper.firesOnDelete(projectName, collName, request.getTriggerDepth());
        final var ids = new ArrayList<String>();
        final var documents = new ArrayList<DbEntry>();
        try (var context = PipelineContext.fromConfiguration(null)) {
            final var held = new HeldRows(context);
            final var limit = configuration.intValue(ConfigKey.DELETE_MAX_MATCHES);
            try (var matches = context.watch(FilterOperatorHelper.processOperator(request.getCondition(), null,
                    projectName, collName, context))) {
                final var iterator = matches.iterator();
                while (iterator.hasNext()) {
                    final var document = iterator.next();
                    if (ids.size() == limit) {
                        return refused(request,
                                new OperationResponse(OperationType.DELETE, ErrorCode.TOO_MANY_DELETE_MATCHES));
                    }
                    ids.add(document.get(Globals.PK_FIELD).asJsonString().getValue());
                    if (hasBeforeTriggers || triggered) {
                        held.hold(document);
                        documents.add(DbEntry.fromJsonObject(projectName, collName, document));
                    }
                }
            }
        } catch (ScriptCallableException scriptFailure) {
            return refused(request, new OperationResponse(OperationType.DELETE, scriptFailure.getMessage(),
                    ScriptOperationHelper.errorCodeFor(scriptFailure.getErrorName())));
        } catch (AggregateLimitException limit) {
            return refused(request, new OperationResponse(OperationType.DELETE, limit.getErrorCode()));
        }
        final var triggerError = hasBeforeTriggers
                ? BeforeTriggerHelper.beforeDeleteAll(projectName, collName, documents, actingUser)
                : null;
        if (triggerError != null) {
            return refused(request, triggerError);
        }
        return new ConditionalDelete(request, ids, triggered ? documents : List.of(), null);
    }

    OperationResponse refusal() {
        return refusal;
    }

    List<DbEntry> captured() {
        return captured;
    }

    OperationResponse execute() throws Exception {
        if (ids.isEmpty()) {
            return new ConditionalDeleteResponse(0);
        }
        reserved = ClusterWriteHelper.deleteReserved(request.getProjectName(), request.getCollectionName(), ids);
        if (reserved == null) {
            return new OperationResponse(OperationType.DELETE, ErrorCode.NOT_COLLECTION_OWNER);
        }
        return new ConditionalDeleteResponse(reserved.removed().size());
    }

    OperationResponse replicated(OperationResponse response) {
        return ClusterWriteHelper.afterDeleteMany(request.getProjectName(), request.getCollectionName(), reserved,
                response);
    }
}
