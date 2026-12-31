package org.ccg.mpp.ops;

import java.util.List;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.ScriptRunMetrics;

public record ScriptRunRecord(String runId, ScriptRunKind kind, String project, String name, String procedureName,
        String collection, String event, String username, String actingUser, long startedAt, long durationMs,
        int attempt, String outcome, String errorName, String errorMessage, List<String> stack,
        ScriptRunMetrics metrics, List<String> logs, boolean logsTruncated) {
    public static final String OUTCOME_OK = "OK";
    public static final String OUTCOME_ERROR = "ERROR";
    public static final String OUTCOME_CANCELLED = "CANCELLED";
    public static final String OUTCOME_SKIPPED = "SKIPPED";
    public static final String OUTCOME_DEAD_LETTERED = "DEAD_LETTERED";
    public static final String OUTCOME_REJECTED = "REJECTED";

    public ScriptRunRecord {
        stack = stack == null ? List.of() : List.copyOf(stack);
        logs = logs == null ? List.of() : List.copyOf(logs);
        metrics = metrics == null ? ScriptRunMetrics.EMPTY : metrics;
    }

    public static String outcomeOf(String errorName) {
        if (errorName == null) {
            return OUTCOME_OK;
        }
        return ScriptErrorNames.CANCELLED.equals(errorName) ? OUTCOME_CANCELLED : OUTCOME_ERROR;
    }

    public static String logged(String outcome, String error) {
        return " outcome=" + outcome + (error == null ? "" : " error=" + error);
    }

    public static String logged(ScriptResult result) {
        return result.isError()
                ? logged(outcomeOf(result.getErrorName()), result.getErrorName() + ": " + result.getErrorMessage())
                : logged(OUTCOME_OK, null);
    }
}
