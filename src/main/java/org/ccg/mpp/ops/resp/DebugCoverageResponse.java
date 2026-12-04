package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugCoverageResponse extends OperationResponse {
    private final List<String> nodes;

    public DebugCoverageResponse(OperationType type, String message, List<String> nodes) {
        super(type, OperationStatus.OK, message);
        this.nodes = List.copyOf(nodes);
    }

    public List<String> getNodes() {
        return nodes;
    }
}
