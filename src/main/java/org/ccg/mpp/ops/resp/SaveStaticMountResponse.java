package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class SaveStaticMountResponse extends OperationResponse {
    private final long version;

    public SaveStaticMountResponse(String message, long version) {
        super(OperationType.SAVE_STATIC_MOUNT, OperationStatus.OK, message);
        this.version = version;
    }

    public long getVersion() {
        return version;
    }
}
