package org.ccg.mpp.cluster.msg;

import java.util.List;
import org.ccg.mpp.ejson.NullsOmitted;

@NullsOmitted
public class LiveStreamsPayload {
    private String project;
    private String entrypointName;
    private List<LiveStreamCount> counts;
    private int closed;

    @SuppressWarnings("unused")
    public LiveStreamsPayload() {
    }

    public LiveStreamsPayload(String project, String entrypointName) {
        this.project = project;
        this.entrypointName = entrypointName;
    }

    public String getProject() {
        return project;
    }

    public String getEntrypointName() {
        return entrypointName;
    }

    public List<LiveStreamCount> getCounts() {
        return counts;
    }

    public void setCounts(List<LiveStreamCount> counts) {
        this.counts = counts;
    }

    public int getClosed() {
        return closed;
    }

    public void setClosed(int closed) {
        this.closed = closed;
    }
}
