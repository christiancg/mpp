package org.ccg.mpp.simplejs.host;

import java.io.Serial;

public final class ScriptSocketException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;
    private final Kind kind;

    public ScriptSocketException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public enum Kind {
        BLOCKED, TIMED_OUT, CLOSED, TLS_FAILED, FAILED
    }
}
