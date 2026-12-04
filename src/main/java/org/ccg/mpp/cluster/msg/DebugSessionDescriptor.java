package org.ccg.mpp.cluster.msg;

import java.util.List;
import org.ccg.mpp.ejson.NullsOmitted;

@NullsOmitted
public class DebugSessionDescriptor {
    private String sessionId;
    private String origin;
    private String username;
    private String project;
    private List<String> kinds;
    private boolean pauseOnThrow;
    private List<DebugBreakpointEntry> breakpoints;
    private long generation;
    private boolean detached;

    @SuppressWarnings("unused")
    public DebugSessionDescriptor() {
    }

    public DebugSessionDescriptor(String sessionId, String origin, String username, String project, List<String> kinds,
            boolean pauseOnThrow, List<DebugBreakpointEntry> breakpoints, long generation, boolean detached) {
        this.sessionId = sessionId;
        this.origin = origin;
        this.username = username;
        this.project = project;
        this.kinds = kinds;
        this.pauseOnThrow = pauseOnThrow;
        this.breakpoints = breakpoints;
        this.generation = generation;
        this.detached = detached;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getOrigin() {
        return origin;
    }

    public String getUsername() {
        return username;
    }

    public String getProject() {
        return project;
    }

    public List<String> getKinds() {
        return kinds;
    }

    public boolean isPauseOnThrow() {
        return pauseOnThrow;
    }

    public List<DebugBreakpointEntry> getBreakpoints() {
        return breakpoints;
    }

    public long getGeneration() {
        return generation;
    }

    public boolean isDetached() {
        return detached;
    }
}
