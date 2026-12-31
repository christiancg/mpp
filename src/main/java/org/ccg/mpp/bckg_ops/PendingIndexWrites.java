package org.ccg.mpp.bckg_ops;

import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.fs.CheckpointGuard;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;

/**
 * A pending document's field-index entry is untrustworthy: index-backed reads must re-evaluate it
 * against the current document. Counts, not a set, so repeated writes to one id stay pending until
 * all of their index updates have completed.
 */
public class PendingIndexWrites {
    private static final Logger logger = Logger.logFor(PendingIndexWrites.class);
    private static final int MARKER_LOCK_STRIPES = 64;
    private final Map<String, Map<String, Integer>> pending = new ConcurrentHashMap<>();
    private final ReentrantLock[] markerLocks = markerLockStripes();
    private final AtomicLong epoch = new AtomicLong();
    private final Map<String, Long> pins = new ConcurrentHashMap<>();
    private final FileSystem fs = IocContainer.get(FileSystem.class);

    private static final class PublishedSingletonGuard implements CheckpointGuard {
        @Override
        public boolean holdsIndexWork(String projectName, String collName) {
            return IocContainer.get(PendingIndexWrites.class).holdsIndexWork(projectName, collName);
        }

        @Override
        public Collection<String> pendingIds(String projectName, String collName) {
            return IocContainer.get(PendingIndexWrites.class).idsFor(projectName, collName);
        }
    }

    public PendingIndexWrites() {
        fs.guardCheckpoints(new PublishedSingletonGuard());
    }

    public long mark(String projectName, String collName, String id) {
        return mark(projectName, collName, List.of(id));
    }

    @FunctionalInterface
    public interface PendingWrite<T> {
        T write() throws Exception;
    }

    public <T> T writeWhilePending(String projectName, String collName, Iterable<String> ids, long generation,
            PendingWrite<T> write) throws Exception {
        try {
            return write.write();
        } catch (Exception e) {
            clear(projectName, collName, ids, generation);
            throw e;
        }
    }

    public long markRecovered(String projectName, String collName, Iterable<String> ids) {
        return mark(projectName, collName, ids, true);
    }

    public long mark(String projectName, String collName, Iterable<String> ids) {
        return mark(projectName, collName, ids, false);
    }

    public boolean holdsIndexWork(String projectName, String collName) {
        final var byId = pending.get(Cache.getCollectionIdentifier(projectName, collName));
        return byId != null && !byId.isEmpty();
    }

    private long mark(String projectName, String collName, Iterable<String> ids, boolean unlogged) {
        final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        final var markerLock = markerLockFor(collIdentifier);
        markerLock.lock();
        try {
            final var byId = pending.computeIfAbsent(collIdentifier, _ -> new ConcurrentHashMap<>());
            for (var id : ids) {
                byId.merge(id, 1, Integer::sum);
            }
            if (unlogged) {
                markDirty(projectName, collName);
            }
            return pins.computeIfAbsent(collIdentifier, _ -> epoch.get());
        } finally {
            markerLock.unlock();
        }
    }

    private void markDirty(String projectName, String collName) {
        try {
            fs.indexMarkers().markDirty(projectName, collName);
        } catch (IOException e) {
            logger.warning("Could not make the index-dirty marker of " + projectName + "|" + collName + " durable while"
                    + " scheduling startup recovery; the ids stay pending in memory: " + e.getMessage());
        }
    }

    public void clear(String projectName, String collName, String id, long generation) {
        clearIn(projectName, collName, Cache.getCollectionIdentifier(projectName, collName), id, generation);
    }

    private void clearIn(String projectName, String collName, String collIdentifier, String id, long generation) {
        final var markerLock = markerLockFor(collIdentifier);
        markerLock.lock();
        try {
            final var pin = pins.get(collIdentifier);
            final var byId = pending.get(collIdentifier);
            if (pin == null || generation < pin || byId == null) {
                return;
            }
            byId.computeIfPresent(id, (_, current) -> current - 1 <= 0 ? null : current - 1);
            if (byId.isEmpty()) {
                fs.indexMarkers().clearDirty(projectName, collName);
            }
        } finally {
            markerLock.unlock();
        }
    }

    public void clear(String projectName, String collName, Iterable<String> ids, long generation) {
        final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        for (var id : ids) {
            clearIn(projectName, collName, collIdentifier, id, generation);
        }
    }

    public void clearCollection(String projectName, String collName) {
        final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        final var markerLock = markerLockFor(collIdentifier);
        markerLock.lock();
        try {
            epoch.incrementAndGet();
            pins.remove(collIdentifier);
            pending.remove(collIdentifier);
        } finally {
            markerLock.unlock();
        }
    }

    public void clearProject(String projectName) {
        final var prefix = projectName + Globals.COLL_IDENTIFIER_SEPARATOR;
        final var collIds = new HashSet<>(pending.keySet());
        collIds.addAll(pins.keySet());
        for (final var collIdentifier : collIds) {
            if (collIdentifier.startsWith(prefix)) {
                clearCollection(projectName, collIdentifier.substring(prefix.length()));
            }
        }
    }

    private ReentrantLock markerLockFor(String collIdentifier) {
        return markerLocks[Math.floorMod(collIdentifier.hashCode(), markerLocks.length)];
    }

    private static ReentrantLock[] markerLockStripes() {
        final var stripes = new ReentrantLock[MARKER_LOCK_STRIPES];
        for (var index = 0; index < MARKER_LOCK_STRIPES; index++) {
            stripes[index] = new ReentrantLock();
        }
        return stripes;
    }

    public Set<String> idsFor(String projectName, String collName) {
        final var byId = pending.get(Cache.getCollectionIdentifier(projectName, collName));
        if (byId == null || byId.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(byId.keySet());
    }
}
