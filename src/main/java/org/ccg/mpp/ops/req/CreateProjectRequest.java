package org.ccg.mpp.ops.req;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.OperationType;

public class CreateProjectRequest extends OperationRequest implements QuotaChangesRequest {
    private JsonObject quotas;

    public CreateProjectRequest(String projectName) {
        super(OperationType.CREATE_PROJECT, projectName, null);
    }

    @Override
    public JsonObject getQuotas() {
        return quotas;
    }

    public void setQuotas(JsonObject quotas) {
        this.quotas = quotas;
    }
}
