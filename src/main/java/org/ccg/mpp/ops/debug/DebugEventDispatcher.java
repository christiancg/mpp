package org.ccg.mpp.ops.debug;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.log.Logger;

final class DebugEventDispatcher {
    private static final int MAX_QUEUED_EVENTS = 10_000;
    private static final Logger logger = Logger.logFor(DebugEventDispatcher.class);

    private final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>(MAX_QUEUED_EVENTS);
    private final DebugEventSink sink;
    private final Runnable onSinkFailure;
    private volatile boolean open;
    private volatile boolean closed;

    DebugEventDispatcher(String sessionId, DebugEventSink sink, boolean openAtOnce, Runnable onSinkFailure) {
        this.sink = sink;
        this.onSinkFailure = onSinkFailure;
        this.open = openAtOnce;
        Thread.ofVirtual().name("debug-events-" + sessionId).start(this::drain);
    }

    void publish(String event) {
        if (!closed && !queue.offer(event)) {
            logger.warning("A debug session's event queue is full; an event was dropped");
        }
    }

    void open() {
        open = true;
    }

    void close() {
        closed = true;
    }

    private void drain() {
        try {
            while (!closed || open && !queue.isEmpty()) {
                if (!open) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(Globals.DEBUG_COMMAND_POLL_MS));
                    continue;
                }
                final var event = queue.poll(Globals.DEBUG_COMMAND_POLL_MS, TimeUnit.MILLISECONDS);
                if (event != null && !sink.deliver(event)) {
                    closed = true;
                    onSinkFailure.run();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
