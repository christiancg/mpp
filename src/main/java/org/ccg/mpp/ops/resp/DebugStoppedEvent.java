package org.ccg.mpp.ops.resp;

import java.util.List;

public class DebugStoppedEvent extends DebugEventResponse {
    public record Where(String node, String kind, String procedure, String module, int line, int column) {
    }

    private final String node;
    private final String kind;
    private final String procedure;
    private final String reason;
    private final List<Integer> breakpointIds;
    private final String module;
    private final int line;
    private final int column;
    private final boolean holdsLocks;

    public DebugStoppedEvent(String sessionId, String runId, Where where, String reason, List<Integer> breakpointIds,
            boolean holdsLocks) {
        super(sessionId, STOPPED, runId);
        this.node = where.node();
        this.kind = where.kind();
        this.procedure = where.procedure();
        this.reason = reason;
        this.breakpointIds = List.copyOf(breakpointIds);
        this.module = where.module();
        this.line = where.line();
        this.column = where.column();
        this.holdsLocks = holdsLocks;
    }

    public String getNode() {
        return node;
    }

    public String getKind() {
        return kind;
    }

    public String getProcedure() {
        return procedure;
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
