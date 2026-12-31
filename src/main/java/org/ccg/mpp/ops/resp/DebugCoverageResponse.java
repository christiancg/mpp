package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugCoverageResponse extends OperationResponse {
    private final List<String> nodeIds;

    public DebugCoverageResponse(OperationType type, String message, List<String> nodeIds) {
        super(type, OperationStatus.OK, message);
        this.nodeIds = List.copyOf(nodeIds);
    }

    public List<String> getNodeIds() {
        return nodeIds;
    }
}
