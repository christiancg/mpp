package org.ccg.mpp.ops;

import java.io.IOException;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.resp.OperationResponse;

final class BulkSaveRefusal {
    private BulkSaveRefusal() {
    }

    static OperationResponse underLock(BulkSaveRequest request, String actingUser) throws IOException {
        final var ownershipError = ClusterWriteHelper.refusalUnderLock(OperationType.BULK_SAVE,
                request.getProjectName(), request.getCollectionName());
        if (ownershipError != null) {
            return ownershipError;
        }
        final var existsError = InsertOnlyGuard.check(request);
        if (existsError != null) {
            return existsError;
        }
        final var schemaError = SchemaValidationHelper.check(request);
        return schemaError != null ? schemaError : BeforeTriggerHelper.beforeBulkSave(request, actingUser);
    }
}
