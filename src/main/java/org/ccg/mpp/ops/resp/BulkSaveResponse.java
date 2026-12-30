package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class BulkSaveResponse extends OperationResponse {
    private List<String> insertedIds;
    private List<String> updatedIds;

    public BulkSaveResponse(String message, List<String> insertedIds, List<String> updatedIds) {
        super(OperationType.BULK_SAVE, OperationStatus.OK, message);
        this.insertedIds = insertedIds;
        this.updatedIds = updatedIds;
    }

    public List<String> getInsertedIds() {
        return insertedIds;
    }

    public void setInsertedIds(List<String> insertedIds) {
        this.insertedIds = insertedIds;
    }

    public List<String> getUpdatedIds() {
        return updatedIds;
    }

    public void setUpdatedIds(List<String> updatedIds) {
        this.updatedIds = updatedIds;
    }
}
