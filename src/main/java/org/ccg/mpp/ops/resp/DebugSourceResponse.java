package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugSourceResponse extends OperationResponse {
    private final String module;
    private final String source;
    private final String sourceHash;

    public DebugSourceResponse(String module, String source, String sourceHash) {
        super(OperationType.DEBUG_SOURCE, OperationStatus.OK, "Source");
        this.module = module;
        this.source = source;
        this.sourceHash = sourceHash;
    }

    public String getModule() {
        return module;
    }

    public String getSource() {
        return source;
    }

    public String getSourceHash() {
        return sourceHash;
    }
}
