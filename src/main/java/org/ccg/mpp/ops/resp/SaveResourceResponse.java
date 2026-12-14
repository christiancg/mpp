package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class SaveResourceResponse extends OperationResponse {
    private final long version;

    public SaveResourceResponse(String message, long version) {
        super(OperationType.SAVE_RESOURCE, OperationStatus.OK, message);
        this.version = version;
    }

    public long getVersion() {
        return version;
    }
}
