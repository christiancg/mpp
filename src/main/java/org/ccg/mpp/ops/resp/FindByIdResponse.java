package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class FindByIdResponse extends OperationResponse {
    private JsonObject document;

    public FindByIdResponse(String message, JsonObject document) {
        super(OperationType.FIND_BY_ID, OperationStatus.OK, message);
        this.document = document;
    }

    public JsonObject getDocument() {
        return document;
    }

    public void setDocument(JsonObject document) {
        this.document = document;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(document));
    }
}
