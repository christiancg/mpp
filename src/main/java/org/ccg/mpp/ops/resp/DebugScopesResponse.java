package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugScopesResponse extends OperationResponse {
    private final List<DebugScope> scopes;

    public DebugScopesResponse(List<DebugScope> scopes) {
        super(OperationType.DEBUG_SCOPES, OperationStatus.OK, "Scopes");
        this.scopes = List.copyOf(scopes);
    }

    public List<DebugScope> getScopes() {
        return scopes;
    }
}
