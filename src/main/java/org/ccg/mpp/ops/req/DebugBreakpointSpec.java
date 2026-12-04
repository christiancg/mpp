package org.ccg.mpp.ops.req;

public class DebugBreakpointSpec {
    private int line;
    private String condition;
    private String hitCondition;
    private String logMessage;

    @SuppressWarnings("unused")
    public DebugBreakpointSpec() {
    }

    public DebugBreakpointSpec(int line, String condition, String hitCondition, String logMessage) {
        this.line = line;
        this.condition = condition;
        this.hitCondition = hitCondition;
        this.logMessage = logMessage;
    }

    public int getLine() {
        return line;
    }

    public void setLine(int line) {
        this.line = line;
    }

    public String getCondition() {
        return condition;
    }

    public void setCondition(String condition) {
        this.condition = condition;
    }

    public String getHitCondition() {
        return hitCondition;
    }

    public void setHitCondition(String hitCondition) {
        this.hitCondition = hitCondition;
    }

    public String getLogMessage() {
        return logMessage;
    }

    public void setLogMessage(String logMessage) {
        this.logMessage = logMessage;
    }
}
