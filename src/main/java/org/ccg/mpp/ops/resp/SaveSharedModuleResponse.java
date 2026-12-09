package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class SaveSharedModuleResponse extends OperationResponse {
    private final long version;

    public SaveSharedModuleResponse(String message, long version) {
        super(OperationType.SAVE_SHARED_MODULE, OperationStatus.OK, message);
        this.version = version;
    }

    public long getVersion() {
        return version;
    }
}
