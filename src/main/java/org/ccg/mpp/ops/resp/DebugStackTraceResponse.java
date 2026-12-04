package org.ccg.mpp.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugStackTraceResponse extends OperationResponse {
    private final List<DebugFrame> frames;
    private final int totalFrames;

    public DebugStackTraceResponse(List<DebugFrame> frames, int totalFrames) {
        super(OperationType.DEBUG_STACK_TRACE, OperationStatus.OK, "Stack trace");
        this.frames = List.copyOf(frames);
        this.totalFrames = totalFrames;
    }

    public List<DebugFrame> getFrames() {
        return frames;
    }

    public int getTotalFrames() {
        return totalFrames;
    }
}
