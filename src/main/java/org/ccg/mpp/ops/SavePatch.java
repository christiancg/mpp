package org.ccg.mpp.ops;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveResponse;

public final class SavePatch {
    private SavePatch() {
    }

    public static JsonObject merged(JsonObject stored, JsonObject patch) {
        final var merged = stored.deepCopy();
        for (final var property : patch.entrySet()) {
            merged.add(property.getKey(), property.getValue().deepCopy());
        }
        return merged;
    }

    public static OperationResponse unmatched(SaveRequest request) {
        return request.getCondition() == null
                ? new OperationResponse(OperationType.SAVE, ErrorCode.DOCUMENT_NOT_FOUND)
                : new ConditionalSaveResponse(0);
    }

    static SaveRequest saveOf(SaveRequest request, BulkSaveRequest merged) {
        final var save = new SaveRequest(request.getProjectName(), request.getCollectionName());
        save.setDocument(merged.getDocuments().getFirst());
        save.setTriggerDepth(request.getTriggerDepth());
        save.setBackgroundFollowOn(request.isBackgroundFollowOn());
        return save;
    }

    static OperationResponse updatedById(OperationResponse response) {
        return response instanceof SaveResponse ? new ConditionalSaveResponse(1) : response;
    }

    public static BulkSaveRequest bulkSaveOf(SaveRequest request, List<JsonObject> mergedDocuments) {
        final var bulk = new BulkSaveRequest(request.getProjectName(), request.getCollectionName());
        bulk.setDocuments(mergedDocuments);
        bulk.setTriggerDepth(request.getTriggerDepth());
        bulk.setBackgroundFollowOn(request.isBackgroundFollowOn());
        return bulk;
    }
}
