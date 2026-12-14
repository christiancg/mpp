package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ListResourcesResponse extends OperationResponse {
    private final List<JsonObject> resources;

    public ListResourcesResponse(String message, List<JsonObject> resources) {
        super(OperationType.LIST_RESOURCES, OperationStatus.OK, message);
        this.resources = resources;
    }

    public List<JsonObject> getResources() {
        return resources;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(resources));
    }
}
