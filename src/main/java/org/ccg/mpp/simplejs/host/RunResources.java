package org.ccg.mpp.simplejs.host;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.log.Logger;

public final class RunResources {
    private static final Logger logger = Logger.logFor(RunResources.class);

    private final ReentrantLock lock = new ReentrantLock();
    private final Set<AutoCloseable> open = new LinkedHashSet<>();
    private final AtomicLong consoleLines = new AtomicLong();
    private final TestRunSlot testRun = new TestRunSlot();
    private final ScriptDoubles doubles = new ScriptDoubles();
    private final SecretRedaction redaction;
    private boolean closed;

    public RunResources() {
        this(null);
    }

    public RunResources(SecretRedaction redaction) {
        this.redaction = redaction == null ? new SecretRedaction() : redaction;
    }

    public SecretRedaction redaction() {
        return redaction;
    }

    public TestRunSlot testRun() {
        return testRun;
    }

    public ScriptDoubles doubles() {
        return doubles;
    }

    public void countConsoleLine() {
        consoleLines.incrementAndGet();
    }

    public long consoleLinesEmitted() {
        return consoleLines.get();
    }

    public boolean register(AutoCloseable resource) {
        lock.lock();
        try {
            if (closed) {
                return false;
            }
            open.add(resource);
            return true;
        } finally {
            lock.unlock();
        }
    }

    public void release(AutoCloseable resource) {
        lock.lock();
        try {
            open.remove(resource);
        } finally {
            lock.unlock();
        }
    }

    public boolean isClosed() {
        lock.lock();
        try {
            return closed;
        } finally {
            lock.unlock();
        }
    }

    public void closePipes() {
        final var pipes = new ArrayList<AutoCloseable>();
        lock.lock();
        try {
            for (final var resource : open) {
                if (resource instanceof PipedScriptSocket) {
                    pipes.add(resource);
                }
            }
            pipes.forEach(open::remove);
        } finally {
            lock.unlock();
        }
        pipes.forEach(RunResources::closeQuietly);
    }

    public void closeAll() {
        final ArrayList<AutoCloseable> closing;
        lock.lock();
        try {
            closed = true;
            closing = new ArrayList<>(open);
            open.clear();
        } finally {
            lock.unlock();
        }
        closing.forEach(RunResources::closeQuietly);
    }

    private static void closeQuietly(AutoCloseable resource) {
        try {
            resource.close();
        } catch (Exception failure) {
            logger.info("A script run resource did not close cleanly: " + failure);
        }
    }
}
