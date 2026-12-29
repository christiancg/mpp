package org.ccg.mpp.ops;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.resp.OperationResponse;

public record BeforeTriggerOutcome(JsonObject document, OperationResponse rejection) {
    public static BeforeTriggerOutcome accepted(JsonObject document) {
        return new BeforeTriggerOutcome(document, null);
    }

    public static BeforeTriggerOutcome rejected(OperationResponse response) {
        return new BeforeTriggerOutcome(null, response);
    }

    public boolean isRejected() {
        return rejection != null;
    }
}
