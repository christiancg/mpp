package org.ccg.mpp.cluster.msg;

public class LiveStreamCount {
    private String project;
    private String entrypointName;
    private int open;

    @SuppressWarnings("unused")
    public LiveStreamCount() {
    }

    public LiveStreamCount(String project, String entrypointName, int open) {
        this.project = project;
        this.entrypointName = entrypointName;
        this.open = open;
    }

    public String getProject() {
        return project;
    }

    public String getEntrypointName() {
        return entrypointName;
    }

    public int getOpen() {
        return open;
    }
}
