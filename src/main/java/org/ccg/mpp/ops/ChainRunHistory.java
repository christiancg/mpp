package org.ccg.mpp.ops;

final class ChainRunHistory {
    private ChainRunHistory() {
    }

    static final String INVALID_ENVELOPE = "InvalidEnvelope";

    static void record(ScriptRunKind kind, String projectName, String name, String procedureName, String definer,
            long startedAt, ScriptOperationHelper.RunOutcome outcome) {
        final var result = outcome.result();
        record(new Run(kind, projectName, name, procedureName, definer, startedAt), outcome,
                result.isError() ? ScriptRunRecord.OUTCOME_ERROR : ScriptRunRecord.OUTCOME_OK, result.getErrorName(),
                result.getErrorMessage());
    }

    static void recordUnsendable(ScriptRunKind kind, String projectName, String name, String procedureName,
            String definer, long startedAt, ScriptOperationHelper.RunOutcome outcome, String reason) {
        record(new Run(kind, projectName, name, procedureName, definer, startedAt), outcome,
                ScriptRunRecord.OUTCOME_ERROR, INVALID_ENVELOPE, reason);
    }

    private record Run(ScriptRunKind kind, String projectName, String name, String procedureName, String definer,
            long startedAt) {
    }

    private static void record(Run run, ScriptOperationHelper.RunOutcome outcome, String outcomeName, String errorName,
            String errorMessage) {
        final var result = outcome.result();
        ScriptRunHistory.record(new ScriptRunRecord(outcome.runId(), run.kind(), run.projectName(), run.name(),
                run.procedureName(), null, null, run.definer(), run.definer(), run.startedAt(),
                System.currentTimeMillis() - run.startedAt(), 1, outcomeName, errorName, errorMessage,
                result.getErrorStack(), result.getMetrics(), result.getLogs(), result.isLogsTruncated()));
    }
}
