package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ListStaticMountsResponse extends OperationResponse {
    private final List<JsonObject> staticMounts;

    public ListStaticMountsResponse(String message, List<JsonObject> staticMounts) {
        super(OperationType.LIST_STATIC_MOUNTS, OperationStatus.OK, message);
        this.staticMounts = staticMounts;
    }

    public List<JsonObject> getStaticMounts() {
        return staticMounts;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(staticMounts));
    }
}
