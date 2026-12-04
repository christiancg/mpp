package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DebugStackTraceRequest extends DebugRunRequest {
    private int startFrame;
    private int levels;

    public DebugStackTraceRequest() {
        super(OperationType.DEBUG_STACK_TRACE);
    }

    public int getStartFrame() {
        return startFrame;
    }

    public void setStartFrame(int startFrame) {
        this.startFrame = startFrame;
    }

    public int getLevels() {
        return levels;
    }

    public void setLevels(int levels) {
        this.levels = levels;
    }
}
