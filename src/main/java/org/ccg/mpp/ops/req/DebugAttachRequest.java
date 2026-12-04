package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class DebugAttachRequest extends OperationRequest {
    private List<String> kinds;
    private Boolean pauseOnThrow;

    public DebugAttachRequest() {
        this(null);
    }

    public DebugAttachRequest(String projectName) {
        super(OperationType.DEBUG_ATTACH, projectName, null);
    }

    public List<String> getKinds() {
        return kinds;
    }

    public void setKinds(List<String> kinds) {
        this.kinds = kinds;
    }

    public Boolean getPauseOnThrow() {
        return pauseOnThrow;
    }

    public void setPauseOnThrow(Boolean pauseOnThrow) {
        this.pauseOnThrow = pauseOnThrow;
    }
}
