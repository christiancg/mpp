package org.ccg.mpp.cluster.msg;

public class LiveStreamCount {
    private String project;
    private String entrypoint;
    private int open;

    @SuppressWarnings("unused")
    public LiveStreamCount() {
    }

    public LiveStreamCount(String project, String entrypoint, int open) {
        this.project = project;
        this.entrypoint = entrypoint;
        this.open = open;
    }

    public String getProject() {
        return project;
    }

    public String getEntrypoint() {
        return entrypoint;
    }

    public int getOpen() {
        return open;
    }
}
