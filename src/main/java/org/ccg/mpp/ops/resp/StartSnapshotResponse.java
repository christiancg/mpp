package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ejson.internal.JsonSizeEstimator;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class StartSnapshotResponse extends OperationResponse {
    private final String snapshotId;
    private final List<String> collections;

    public StartSnapshotResponse(String message, String snapshotId, List<String> collections) {
        super(OperationType.START_SNAPSHOT, OperationStatus.OK, message);
        this.snapshotId = snapshotId;
        this.collections = collections;
    }

    public String getSnapshotId() {
        return snapshotId;
    }

    public List<String> getCollections() {
        return collections;
    }

    @Override
    public int estimatedJsonChars() {
        return withPayloadChars(JsonSizeEstimator.estimateStrings(collections) + snapshotId.length());
    }
}
