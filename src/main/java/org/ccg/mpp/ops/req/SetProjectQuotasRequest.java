package org.ccg.mpp.ops.req;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.OperationType;

public class SetProjectQuotasRequest extends OperationRequest implements QuotaChangesRequest {
    private JsonObject quotas;

    public SetProjectQuotasRequest(String projectName) {
        super(OperationType.SET_PROJECT_QUOTAS, projectName, null);
    }

    @Override
    public JsonObject getQuotas() {
        return quotas;
    }

    public void setQuotas(JsonObject quotas) {
        this.quotas = quotas;
    }
}
