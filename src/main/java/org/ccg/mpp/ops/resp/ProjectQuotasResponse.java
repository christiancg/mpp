package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ProjectQuotasResponse extends OperationResponse {
    private final String projectName;
    private final JsonObject quotas;

    public ProjectQuotasResponse(String message, String projectName, JsonObject quotas) {
        super(OperationType.SET_PROJECT_QUOTAS, OperationStatus.OK, message);
        this.projectName = projectName;
        this.quotas = quotas;
    }

    public String getProjectName() {
        return projectName;
    }

    public JsonObject getQuotas() {
        return quotas;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(quotas));
    }
}
