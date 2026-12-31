package org.ccg.mpp.ops.resp;

import java.util.List;
import java.util.UUID;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugAttachResponse extends OperationResponse implements DeliveryTracked {
    private final String sessionId;
    private final List<String> nodeIds;

    public DebugAttachResponse(String sessionId, List<String> nodeIds) {
        super(OperationType.DEBUG_ATTACH, OperationStatus.OK, "Debug session attached");
        this.sessionId = sessionId;
        this.nodeIds = List.copyOf(nodeIds);
    }

    public String getSessionId() {
        return sessionId;
    }

    public List<String> getNodeIds() {
        return nodeIds;
    }

    @Override
    public UUID deliveredSubscriptionId() {
        return UUID.fromString(sessionId);
    }
}
