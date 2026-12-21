package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class CloseLiveStreamsRequest extends OperationRequest {
    private String entrypointName;

    public CloseLiveStreamsRequest() {
        super(OperationType.CLOSE_LIVE_STREAMS, null, null);
    }

    public CloseLiveStreamsRequest(String projectName, String entrypointName) {
        super(OperationType.CLOSE_LIVE_STREAMS, projectName, null);
        this.entrypointName = entrypointName;
    }

    public String getEntrypointName() {
        return entrypointName;
    }

    public void setEntrypointName(String entrypointName) {
        this.entrypointName = entrypointName;
    }
}
