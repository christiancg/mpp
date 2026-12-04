package org.ccg.mpp.ops.debug;

@FunctionalInterface
public interface DebugEventSink {
    boolean deliver(String frameJson);
}
