package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class CloseLiveStreamsResponse extends OperationResponse {
    private final long closed;

    public CloseLiveStreamsResponse(String message, long closed) {
        super(OperationType.CLOSE_LIVE_STREAMS, OperationStatus.OK, message);
        this.closed = closed;
    }

    public long getClosed() {
        return closed;
    }
}
