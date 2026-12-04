package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DebugSourceRequest extends DebugRunRequest {
    private String module;

    public DebugSourceRequest() {
        super(OperationType.DEBUG_SOURCE);
    }

    public String getModule() {
        return module;
    }

    public void setModule(String module) {
        this.module = module;
    }
}
