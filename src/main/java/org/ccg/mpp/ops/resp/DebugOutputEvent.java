package org.ccg.mpp.ops.resp;

public class DebugOutputEvent extends DebugEventResponse {
    public static final String CONSOLE = "console";
    public static final String LOGPOINT = "logpoint";

    private final String category;
    private final String text;

    public DebugOutputEvent(String sessionId, String runId, String category, String text) {
        super(sessionId, OUTPUT, runId);
        this.category = category;
        this.text = text;
    }

    public String getCategory() {
        return category;
    }

    public String getText() {
        return text;
    }
}
