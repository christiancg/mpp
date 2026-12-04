package org.ccg.mpp.simplejs.debug;

public final class DebugEvaluationException extends RuntimeException {
    private final String errorName;

    public DebugEvaluationException(String errorName, String message) {
        super(message);
        this.errorName = errorName;
    }

    public String errorName() {
        return errorName;
    }
}
