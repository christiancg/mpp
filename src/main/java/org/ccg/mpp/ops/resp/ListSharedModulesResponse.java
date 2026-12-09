package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ListSharedModulesResponse extends OperationResponse {
    private final List<JsonObject> sharedModules;

    public ListSharedModulesResponse(String message, List<JsonObject> sharedModules) {
        super(OperationType.LIST_SHARED_MODULES, OperationStatus.OK, message);
        this.sharedModules = sharedModules;
    }

    public List<JsonObject> getSharedModules() {
        return sharedModules;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(sharedModules));
    }
}
