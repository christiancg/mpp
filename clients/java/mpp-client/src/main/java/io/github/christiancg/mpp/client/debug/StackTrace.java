package io.github.christiancg.mpp.client.debug;

import java.util.List;

public record StackTrace(List<StackFrame> frames, int totalFrames) {
    public StackTrace {
        frames = List.copyOf(frames);
    }
}
