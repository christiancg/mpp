package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class MoveFileResponse extends OperationResponse {
    private final String path;
    private final String version;
    private final int movedCount;

    public MoveFileResponse(String path, String version, int movedCount) {
        super(OperationType.MOVE_FILE, OperationStatus.OK, "Moved");
        this.path = path;
        this.version = version;
        this.movedCount = movedCount;
    }

    public String getPath() {
        return path;
    }

    public String getVersion() {
        return version;
    }

    public int getMovedCount() {
        return movedCount;
    }
}
