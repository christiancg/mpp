package org.ccg.mpp.simplejs.debug;

import java.util.concurrent.atomic.AtomicLong;

public final class DebugPort {
    private volatile DebugController controller;
    private final AtomicLong pausedMillis = new AtomicLong();

    public synchronized boolean attach(DebugController candidate) {
        if (controller != null) {
            return false;
        }
        controller = candidate;
        return true;
    }

    public synchronized void detach(DebugController attached) {
        if (controller == attached) {
            controller = null;
        }
    }

    public DebugController controller() {
        return controller;
    }

    public void addPausedMillis(long millis) {
        pausedMillis.addAndGet(millis);
    }

    public long pausedMillis() {
        return pausedMillis.get();
    }
}
