package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class SetProjectQuotasResponse extends OperationResponse {
    private final String project;
    private final JsonObject quotas;

    public SetProjectQuotasResponse(String message, String projectName, JsonObject quotas) {
        super(OperationType.SET_PROJECT_QUOTAS, OperationStatus.OK, message);
        this.project = projectName;
        this.quotas = quotas;
    }

    public String getProjectName() {
        return project;
    }

    public JsonObject getQuotas() {
        return quotas;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(quotas));
    }
}
