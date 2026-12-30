package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class ReadSnapshotResponse extends OperationResponse {
    private final List<JsonObject> results;
    private final String next;
    private final boolean done;

    public ReadSnapshotResponse(String message, List<JsonObject> results, String next, boolean done) {
        super(OperationType.READ_SNAPSHOT, OperationStatus.OK, message);
        this.results = results;
        this.next = next;
        this.done = done;
    }

    public List<JsonObject> getResults() {
        return results;
    }

    public String getNext() {
        return next;
    }

    public boolean isDone() {
        return done;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimate(results));
    }
}
