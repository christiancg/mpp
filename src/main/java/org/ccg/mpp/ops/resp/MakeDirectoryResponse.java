package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class MakeDirectoryResponse extends OperationResponse {
    private final String path;
    private final String version;
    private final int createdCount;

    public MakeDirectoryResponse(String path, String version, int createdCount) {
        super(OperationType.MAKE_DIRECTORY, OperationStatus.OK, "Directory created");
        this.path = path;
        this.version = version;
        this.createdCount = createdCount;
    }

    public String getPath() {
        return path;
    }

    public String getVersion() {
        return version;
    }

    public int getCreatedCount() {
        return createdCount;
    }
}
