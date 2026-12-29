package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class StartSnapshotRequest extends OperationRequest {
    private List<String> collections;

    public StartSnapshotRequest(String projectName) {
        super(OperationType.START_SNAPSHOT, projectName, null);
    }

    public List<String> getCollections() {
        return collections;
    }

    public void setCollections(List<String> collections) {
        this.collections = collections;
    }
}
