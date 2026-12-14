package org.ccg.mpp.ops.resource;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.resp.OperationResponse;

public record KindOutcome(JsonObject body, OperationResponse refusal) {
    static KindOutcome of(JsonObject body) {
        return new KindOutcome(body, null);
    }

    static KindOutcome refused(OperationResponse refusal) {
        return new KindOutcome(null, refusal);
    }

    static KindOutcome invalid(String reason) {
        return refused(new OperationResponse(OperationType.SAVE_RESOURCE,
                ErrorCode.INVALID_RESOURCE.getDefaultMessage() + ": " + reason, ErrorCode.INVALID_RESOURCE));
    }
}
