package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DeleteFileResponse extends OperationResponse {
    private final int deletedCount;

    public DeleteFileResponse(int deletedCount) {
        super(OperationType.DELETE_FILE, OperationStatus.OK, "Files deleted");
        this.deletedCount = deletedCount;
    }

    public int getDeletedCount() {
        return deletedCount;
    }
}
