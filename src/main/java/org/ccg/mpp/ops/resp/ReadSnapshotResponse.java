package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ReadSnapshotResponse extends OperationResponse {
    private final List<JsonObject> documents;
    private final String next;
    private final boolean done;

    public ReadSnapshotResponse(String message, List<JsonObject> documents, String next, boolean done) {
        super(OperationType.READ_SNAPSHOT, OperationStatus.OK, message);
        this.documents = documents;
        this.next = next;
        this.done = done;
    }

    public List<JsonObject> getDocuments() {
        return documents;
    }

    public String getNext() {
        return next;
    }

    public boolean isDone() {
        return done;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(documents));
    }
}
