package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.quota.QuotaChanges;

public interface QuotaChangesRequest {
    JsonObject getQuotas();

    default List<QuotaChanges.Change> getQuotaChanges() {
        return QuotaChanges.parse(getQuotas());
    }
}
