package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ListStaticMountsResponse extends OperationResponse {
    private final List<JsonObject> mounts;

    public ListStaticMountsResponse(String message, List<JsonObject> mounts) {
        super(OperationType.LIST_STATIC_MOUNTS, OperationStatus.OK, message);
        this.mounts = mounts;
    }

    public List<JsonObject> getMounts() {
        return mounts;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(mounts));
    }
}
