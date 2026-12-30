package org.ccg.mpp.cluster.msg;

public class TriggerRunRow {
    private String triggerRunId;
    private String status;
    private String project;
    private String collection;
    private String triggerName;
    private String procedureName;
    private String event;
    private int attempts;
    private String lastError;
    private long firedAt;
    private long nextAttemptAt;

    @SuppressWarnings("unused")
    public TriggerRunRow() {
    }

    public TriggerRunRow(String triggerRunId, String status, String project, String collection, String triggerName,
            String procedureName, String event, int attempts, String lastError, long firedAt, long nextAttemptAt) {
        this.triggerRunId = triggerRunId;
        this.status = status;
        this.project = project;
        this.collection = collection;
        this.triggerName = triggerName;
        this.procedureName = procedureName;
        this.event = event;
        this.attempts = attempts;
        this.lastError = lastError;
        this.firedAt = firedAt;
        this.nextAttemptAt = nextAttemptAt;
    }

    public String getTriggerRunId() {
        return triggerRunId;
    }

    public String getStatus() {
        return status;
    }

    public String getProject() {
        return project;
    }

    public String getCollection() {
        return collection;
    }

    public String getTriggerName() {
        return triggerName;
    }

    public String getProcedureName() {
        return procedureName;
    }

    public String getEvent() {
        return event;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public long getFiredAt() {
        return firedAt;
    }

    public long getNextAttemptAt() {
        return nextAttemptAt;
    }
}
