package org.ccg.mpp.simplejs.host;

final class ScriptRequestRefusal extends RuntimeException {
    enum Reason {
        OUT_OF_SCOPE, INVALID, FORBIDDEN, UNKNOWN_USER, SCHEMA, UNREADABLE_REPLY
    }

    private final Reason reason;
    private final String errorCode;

    ScriptRequestRefusal(Reason reason, String errorCode, String message) {
        super(message);
        this.reason = reason;
        this.errorCode = errorCode;
    }

    Reason reason() {
        return reason;
    }

    String errorCode() {
        return errorCode;
    }
}
