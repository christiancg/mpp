package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.debug.DebugHandler;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.DebugSession;

@FunctionalInterface
public interface DebugAttacher {
    DebugSession attach(String project, DebugOptions options, DebugHandler handler);
}
