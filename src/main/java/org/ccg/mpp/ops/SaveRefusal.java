package org.ccg.mpp.ops;

import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.OperationResponse;

final class SaveRefusal {
    private SaveRefusal() {
    }

    static OperationResponse check(SaveRequest request, String actingUser) throws Exception {
        final var ownershipError = ClusterWriteHelper.refusalUnderLock(OperationType.SAVE, request.getProjectName(),
                request.getCollectionName());
        if (ownershipError != null) {
            return ownershipError;
        }
        final var existsError = InsertOnlyGuard.check(request);
        if (existsError != null) {
            return existsError;
        }
        final var schemaError = SchemaValidationHelper.check(request);
        if (schemaError != null) {
            return schemaError;
        }
        return BeforeTriggerHelper.beforeSave(request, actingUser);
    }
}
