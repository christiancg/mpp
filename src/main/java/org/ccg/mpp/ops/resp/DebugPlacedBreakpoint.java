package org.ccg.mpp.ops.resp;

public class DebugPlacedBreakpoint {
    private final int id;
    private final int line;
    private final boolean verified;
    private final String message;

    public DebugPlacedBreakpoint(int id, int line, boolean verified, String message) {
        this.id = id;
        this.line = line;
        this.verified = verified;
        this.message = message;
    }

    public int getId() {
        return id;
    }

    public int getLine() {
        return line;
    }

    public boolean isVerified() {
        return verified;
    }

    public String getMessage() {
        return message;
    }
}
