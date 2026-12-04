package org.ccg.mpp.cluster.msg;

import org.ccg.mpp.ejson.NullsOmitted;

@NullsOmitted
public class DebugBreakpointEntry {
    private String module;
    private int id;
    private int line;
    private String condition;
    private String hitCondition;
    private String logMessage;

    @SuppressWarnings("unused")
    public DebugBreakpointEntry() {
    }

    public DebugBreakpointEntry(String module, int id, int line, String condition, String hitCondition,
            String logMessage) {
        this.module = module;
        this.id = id;
        this.line = line;
        this.condition = condition;
        this.hitCondition = hitCondition;
        this.logMessage = logMessage;
    }

    public String getModule() {
        return module;
    }

    public int getId() {
        return id;
    }

    public int getLine() {
        return line;
    }

    public String getCondition() {
        return condition;
    }

    public String getHitCondition() {
        return hitCondition;
    }

    public String getLogMessage() {
        return logMessage;
    }
}
