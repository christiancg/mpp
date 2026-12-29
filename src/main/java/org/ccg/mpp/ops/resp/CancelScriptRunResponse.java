package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class CancelScriptRunResponse extends OperationResponse {
    private final boolean cancelled;

    public CancelScriptRunResponse(String message, boolean cancelled) {
        super(OperationType.CANCEL_SCRIPT_RUN, OperationStatus.OK, message);
        this.cancelled = cancelled;
    }

    public boolean isCancelled() {
        return cancelled;
    }
}
