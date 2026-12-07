package org.ccg.mpp.simplejs.host;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.log.Logger;

public final class RunResources {
    private static final Logger logger = Logger.logFor(RunResources.class);

    private final ReentrantLock lock = new ReentrantLock();
    private final Set<AutoCloseable> open = new LinkedHashSet<>();
    private boolean closed;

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
        for (final var resource : closing) {
            try {
                resource.close();
            } catch (Exception failure) {
                logger.info("A script run resource did not close cleanly: " + failure);
            }
        }
    }
}
