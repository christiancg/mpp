package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugStoppedEvent extends DebugEventResponse {
    public record Where(String nodeId, String kind, String procedureName, String module, int line, int column) {
    }

    private final String nodeId;
    private final String kind;
    private final String procedureName;
    private final String reason;
    private final List<Integer> breakpointIds;
    private final String module;
    private final int line;
    private final int column;
    private final boolean holdsLocks;

    public DebugStoppedEvent(String sessionId, String runId, Where where, String reason, List<Integer> breakpointIds,
            boolean holdsLocks) {
        super(sessionId, STOPPED, runId);
        this.nodeId = where.nodeId();
        this.kind = where.kind();
        this.procedureName = where.procedureName();
        this.reason = reason;
        this.breakpointIds = List.copyOf(breakpointIds);
        this.module = where.module();
        this.line = where.line();
        this.column = where.column();
        this.holdsLocks = holdsLocks;
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getKind() {
        return kind;
    }

    public String getProcedureName() {
        return procedureName;
    }

    public String getReason() {
        return reason;
    }

    public List<Integer> getBreakpointIds() {
        return breakpointIds;
    }

    public String getModule() {
        return module;
    }

    public int getLine() {
        return line;
    }

    public int getColumn() {
        return column;
    }

    public boolean isHoldsLocks() {
        return holdsLocks;
    }
}
