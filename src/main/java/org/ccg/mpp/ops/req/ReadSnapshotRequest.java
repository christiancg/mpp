package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class ReadSnapshotRequest extends OperationRequest {
    private String snapshotId;
    private String after;
    private int limit;

    public ReadSnapshotRequest(String projectName, String collectionName) {
        super(OperationType.READ_SNAPSHOT, projectName, collectionName);
    }

    public String getSnapshotId() {
        return snapshotId;
    }

    public void setSnapshotId(String snapshotId) {
        this.snapshotId = snapshotId;
    }

    public String getAfter() {
        return after;
    }

    public void setAfter(String after) {
        this.after = after;
    }

    public int getLimit() {
        return limit;
    }

    public void setLimit(int limit) {
        this.limit = limit;
    }
}
