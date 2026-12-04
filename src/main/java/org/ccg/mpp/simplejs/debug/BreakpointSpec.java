package org.ccg.mpp.simplejs.debug;

public record BreakpointSpec(int id, int line, String condition, HitCondition hitCondition, String logMessage) {
    public boolean isLogpoint() {
        return logMessage != null;
    }
}
