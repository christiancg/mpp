package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class DebugSetBreakpointsRequest extends DebugSessionRequest {
    private String procedureName;
    private String script;
    private List<DebugBreakpointSpec> breakpoints;

    public DebugSetBreakpointsRequest() {
        super(OperationType.DEBUG_SET_BREAKPOINTS);
    }

    public String getProcedureName() {
        return procedureName;
    }

    public void setProcedureName(String procedureName) {
        this.procedureName = procedureName;
    }

    public String getScript() {
        return script;
    }

    public void setScript(String script) {
        this.script = script;
    }

    public List<DebugBreakpointSpec> getBreakpoints() {
        return breakpoints;
    }

    public void setBreakpoints(List<DebugBreakpointSpec> breakpoints) {
        this.breakpoints = breakpoints;
    }
}
