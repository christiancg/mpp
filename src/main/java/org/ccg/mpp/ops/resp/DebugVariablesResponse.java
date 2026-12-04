package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugVariablesResponse extends OperationResponse {
    private final List<DebugVariable> variables;

    public DebugVariablesResponse(List<DebugVariable> variables) {
        super(OperationType.DEBUG_VARIABLES, OperationStatus.OK, "Variables");
        this.variables = List.copyOf(variables);
    }

    public List<DebugVariable> getVariables() {
        return variables;
    }
}
