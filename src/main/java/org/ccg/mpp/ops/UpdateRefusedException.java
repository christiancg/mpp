package org.ccg.mpp.ops;

import org.ccg.mpp.ops.resp.OperationResponse;

public class UpdateRefusedException extends RuntimeException {
    UpdateRefusedException(String problem) {
        super(problem, null, false, false);
    }

    UpdateRefusedException forField(String documentId, String fieldName) {
        return new UpdateRefusedException(documentId + ", can't set " + fieldName + ": " + getMessage());
    }

    UpdateRefusedException forDocument(String documentId) {
        return new UpdateRefusedException(documentId + ", " + getMessage());
    }

    public OperationResponse response() {
        return new OperationResponse(OperationType.SAVE,
                ErrorCode.UPDATE_NOT_APPLICABLE.getDefaultMessage() + ": " + getMessage(),
                ErrorCode.UPDATE_NOT_APPLICABLE);
    }
}
