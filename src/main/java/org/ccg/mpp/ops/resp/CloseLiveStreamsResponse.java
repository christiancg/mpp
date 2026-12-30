package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class CloseLiveStreamsResponse extends OperationResponse {
    private final long closedCount;

    public CloseLiveStreamsResponse(String message, long closedCount) {
        super(OperationType.CLOSE_LIVE_STREAMS, OperationStatus.OK, message);
        this.closedCount = closedCount;
    }

    public long getClosedCount() {
        return closedCount;
    }
}
