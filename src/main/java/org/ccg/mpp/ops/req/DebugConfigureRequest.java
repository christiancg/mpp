package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class DebugConfigureRequest extends DebugSessionRequest {
    private List<String> kinds;
    private Boolean pauseOnThrow;

    public DebugConfigureRequest() {
        super(OperationType.DEBUG_CONFIGURE);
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
