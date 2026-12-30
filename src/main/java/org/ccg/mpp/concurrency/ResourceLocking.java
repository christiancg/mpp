package org.ccg.mpp.concurrency;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ex.CollectionBusyException;

/**
 * The locks here are always acquired <em>above</em> the per-file locks held inside
 * {@code FileSystem}, never the other way around, or the two tiers deadlock.
 */
public class ResourceLocking {
    private static final Map<String, ReadTrackingLock> locks = new ConcurrentHashMap<>();
    private static final SettleGates gates = new SettleGates();
    private static final long NO_DEADLINE = Long.MAX_VALUE;

    public static void useDeferredApplyHook(DeferredApplyHook hook) {
        DeferredApplyGate.use(hook);
    }

    private ReadTrackingLock lockFor(String lockName) {
        return locks.computeIfAbsent(lockName, _ -> new ReadTrackingLock());
    }

    private enum Mode {
        READ, WRITE, POINT
    }

    private static Lock side(ReentrantReadWriteLock lock, Mode mode) {
        return mode == Mode.WRITE ? lock.writeLock() : lock.readLock();
    }

    private static SettleGates.Gate gateFor(String lockName, Mode mode) {
        return gates.blocking(lockName, mode == Mode.POINT);
    }

    private static boolean passesGate(String lockName, ReentrantReadWriteLock lock, Mode mode) {
        if (gateFor(lockName, mode) == null) {
            return true;
        }
        side(lock, mode).unlock();
        return false;
    }

    private boolean isStillMapped(String lockName, ReentrantReadWriteLock lock, Mode mode) {
        if (locks.get(lockName) == lock) {
            return true;
        }
        side(lock, mode).unlock();
        return false;
    }

    private boolean tryAcquireNow(String lockName, Mode mode) {
        while (true) {
            if (gateFor(lockName, mode) != null) {
                return false;
            }
            final var lock = lockFor(lockName);
            if (!side(lock, mode).tryLock()) {
                return false;
            }
            if (isStillMapped(lockName, lock, mode)) {
                return passesGate(lockName, lock, mode) && granted(lockName, lock, mode);
            }
        }
    }

    private static boolean granted(String lockName, ReadTrackingLock lock, Mode mode) {
        if (mode == Mode.READ) {
            lock.longReadGranted();
        }
        if (mode == Mode.WRITE && lock.getWriteHoldCount() == 1) {
            DeferredApplyGate.applyQuietly(lockName);
        }
        return true;
    }

    private void applyDeferredWritesBeforeReading(String lockName, long deadlineMillis) throws InterruptedException {
        if (expired(deadlineMillis) || DeferredApplyGate.applied(lockName)) {
            return;
        }
        final var held = locks.get(lockName);
        if (held != null && (held.getReadHoldCount() > 0 || held.isWriteLockedByCurrentThread())) {
            return;
        }
        final var bound = System.currentTimeMillis() + Globals.DEFERRED_APPLY_LOCK_WAIT_MS;
        if (tryAcquireBy(lockName, Mode.WRITE, Math.min(deadlineMillis, bound))) {
            releaseWrite(lockName);
        }
    }

    private static boolean bargesForPoint(ReadTrackingLock lock, Mode mode) {
        return mode == Mode.POINT && lock.bargeForPoint();
    }

    private boolean tryAcquireBy(String lockName, Mode mode, long deadlineMillis) throws InterruptedException {
        if (mode != Mode.WRITE) {
            applyDeferredWritesBeforeReading(lockName, deadlineMillis);
        }
        while (true) {
            final var gate = gateFor(lockName, mode);
            if (gate != null) {
                if (!SettleGates.await(gate, deadlineMillis, NO_DEADLINE)) {
                    return false;
                }
                continue;
            }
            final var lock = lockFor(lockName);
            if (bargesForPoint(lock, mode)) {
                if (isStillMapped(lockName, lock, mode) && passesGate(lockName, lock, mode)) {
                    return true;
                }
                continue;
            }
            if (deadlineMillis == NO_DEADLINE) {
                side(lock, mode).lockInterruptibly();
            } else if (!side(lock, mode).tryLock(Math.max(deadlineMillis - System.currentTimeMillis(), 0),
                    TimeUnit.MILLISECONDS)) {
                return false;
            }
            if (isStillMapped(lockName, lock, mode) && passesGate(lockName, lock, mode)) {
                return granted(lockName, lock, mode);
            }
        }
    }

    public SettleWindow openSettleWindow(String projectName, String collName) {
        final var lockName = Cache.getCollectionIdentifier(projectName, collName);
        final var lock = locks.get(lockName);
        if (lock == null || !lock.isWriteLockedByCurrentThread() || lock.getWriteHoldCount() != 1
                || lock.getReadHoldCount() != 0) {
            return SettleWindow.exclusive();
        }
        final var gate = gates.open(lockName);
        lock.readLock().lock();
        lock.writeLock().unlock();
        return new SettleWindow(this, lockName, gate, lock);
    }

    ReentrantReadWriteLock relockExclusive(String lockName) {
        while (true) {
            final var lock = lockFor(lockName);
            lock.writeLock().lock();
            if (locks.get(lockName) == lock) {
                return lock;
            }
            lock.writeLock().unlock();
        }
    }

    void closeGate(String lockName, SettleGates.Gate gate) {
        gates.close(lockName, gate);
    }

    public List<String> acquirePointReadLock(boolean dirtyRead, String collIdentifier, long timeoutMillis)
            throws InterruptedException {
        if (dirtyRead) {
            return List.of();
        }
        final var acquired = acquireForRequest(collIdentifier, Mode.POINT, deadlineFor(timeoutMillis));
        return acquired ? List.of(collIdentifier) : null;
    }

    private boolean acquireForRequest(String lockName, Mode mode, long deadlineMillis) throws InterruptedException {
        while (true) {
            final var slice = Math.min(deadlineMillis, System.currentTimeMillis() + Globals.FENCE_RECHECK_MS);
            if (tryAcquireBy(lockName, mode, slice)) {
                if (DeferredApplyGate.applied(lockName)) {
                    return true;
                }
                releaseRequestRead(lockName, mode);
                return false;
            }
            if (CollectionFences.contains(lockName) || expired(deadlineMillis)) {
                return false;
            }
        }
    }

    private void releaseRequestRead(String lockName, Mode mode) {
        if (mode == Mode.POINT) {
            releasePointReadLocks(List.of(lockName));
        } else {
            releaseReadByName(lockName);
        }
    }

    public boolean deferredWritesPending(Collection<String> lockNames) {
        return DeferredApplyGate.anyPending(lockNames);
    }

    private static long deadlineFor(long timeoutMillis) {
        return timeoutMillis > 0 ? System.currentTimeMillis() + timeoutMillis : NO_DEADLINE;
    }

    private static boolean expired(long deadlineMillis) {
        return deadlineMillis != NO_DEADLINE && deadlineMillis <= System.currentTimeMillis();
    }

    private boolean tryAcquireWithin(String lockName, Mode mode, long timeoutMillis) throws InterruptedException {
        return tryAcquireBy(lockName, mode, System.currentTimeMillis() + timeoutMillis);
    }

    public void lockWrite(String lockName) throws InterruptedException {
        tryAcquireBy(lockName, Mode.WRITE, NO_DEADLINE);
    }

    public boolean holdsCollectionLock(String projectName, String collName) {
        final var lock = locks.get(Cache.getCollectionIdentifier(projectName, collName));
        return lock != null && (lock.getReadHoldCount() > 0 || lock.isWriteLockedByCurrentThread());
    }

    public boolean releaseWrite(String lockName) {
        final var lock = locks.get(lockName);
        if (lock != null && lock.isWriteLockedByCurrentThread()) {
            lock.writeLock().unlock();
            if (!lock.isWriteLockedByCurrentThread()) {
                CollectionFences.remove(lockName);
            }
            return true;
        }
        return false;
    }

    public void fence(Collection<String> collIdentifiers) {
        for (final var collIdentifier : collIdentifiers) {
            final var lock = locks.get(collIdentifier);
            if (lock != null && lock.isWriteLockedByCurrentThread()) {
                CollectionFences.add(collIdentifier);
            }
        }
    }

    public boolean fences(Collection<String> collIdentifiers) {
        return CollectionFences.any(collIdentifiers);
    }

    public void lockReadByName(String lockName) throws InterruptedException {
        tryAcquireBy(lockName, Mode.READ, NO_DEADLINE);
    }

    public void releaseReadByName(String lockName) {
        final var lock = locks.get(lockName);
        if (lock != null && lock.getReadHoldCount() > 0) {
            lock.longReadReleased();
            lock.readLock().unlock();
        }
    }

    public void releasePointReadLocks(List<String> acquired) {
        for (final var lockName : acquired) {
            final var lock = locks.get(lockName);
            if (lock != null && lock.getReadHoldCount() > 0) {
                lock.readLock().unlock();
            }
        }
    }

    public int longReaders(String lockName) {
        final var lock = locks.get(lockName);
        return lock == null ? 0 : lock.longReaders();
    }

    public void lock(String projectName, String collName) throws InterruptedException {
        lockWrite(Cache.getCollectionIdentifier(projectName, collName));
    }

    public void release(String projectName, String collName) {
        releaseWrite(projectName, collName);
    }

    public boolean releaseWrite(String projectName, String collName) {
        return releaseWrite(Cache.getCollectionIdentifier(projectName, collName));
    }

    public boolean isWriteLockedByCurrentThread(String lockName) {
        return lockFor(lockName).isWriteLockedByCurrentThread();
    }

    public boolean tryLockWrite(String projectName, String collName) {
        return tryAcquireNow(Cache.getCollectionIdentifier(projectName, collName), Mode.WRITE);
    }

    public interface LockedAction<T> {
        T run() throws Exception;
    }

    // Sorted order, so two callers with overlapping sets cannot deadlock. Write locks are thread-owned:
    // the action must complete on this thread, or releaseWrite silently no-ops and strands the lock.
    public <T> T withWriteLocks(Collection<String> collIdentifiers, long timeoutMillis, LockedAction<T> action)
            throws Exception {
        final var acquired = acquireWriteLocks(collIdentifiers, timeoutMillis);
        try {
            return action.run();
        } finally {
            releaseWriteLocks(acquired);
        }
    }

    public <T> T withRetiringCollectionLocks(String projectName, Collection<String> collNames, long timeoutMillis,
            LockedAction<T> action) throws Exception {
        final var collIdentifiers = collNames.stream()
                .map(collName -> Cache.getCollectionIdentifier(projectName, collName)).toList();
        final var acquired = acquireWriteLocks(collIdentifiers, Math.max(1L, timeoutMillis));
        try {
            return action.run();
        } finally {
            releaseWriteLocks(acquired);
            for (final var collName : collNames) {
                removeLock(projectName, collName);
            }
        }
    }

    private List<String> acquireWriteLocks(Collection<String> collIdentifiers, long timeoutMillis)
            throws InterruptedException {
        final var acquired = new ArrayList<String>();
        final var deadline = deadlineFor(timeoutMillis);
        try {
            for (final var collIdentifier : new TreeSet<>(collIdentifiers)) {
                if (expired(deadline) || !tryAcquireBy(collIdentifier, Mode.WRITE, deadline)) {
                    throw new CollectionBusyException(collIdentifier, timeoutMillis);
                }
                acquired.add(collIdentifier);
            }
            return acquired;
        } catch (InterruptedException | RuntimeException | Error failure) {
            releaseWriteLocks(acquired);
            throw failure;
        }
    }

    public List<String> acquireWriteLocksNotHeld(Collection<String> collIdentifiers, long timeoutMillis)
            throws InterruptedException {
        return acquireWriteLocks(notHeldByCurrentThread(collIdentifiers), timeoutMillis);
    }

    private List<String> notHeldByCurrentThread(Collection<String> collIdentifiers) {
        return collIdentifiers.stream().filter(held -> !isWriteLockedByCurrentThread(held)).toList();
    }

    public void releaseWriteLocksHeldByCurrentThread(Collection<String> collIdentifiers) {
        for (final var collIdentifier : new TreeSet<>(collIdentifiers)) {
            while (isWriteLockedByCurrentThread(collIdentifier)) {
                releaseWrite(collIdentifier);
            }
        }
    }

    private void releaseWriteLocks(List<String> acquired) {
        for (final var collIdentifier : acquired) {
            releaseWrite(collIdentifier);
        }
    }

    // Transactions hold their write locks until commit/rollback; the timeout is what stops two of
    // them deadlocking, by making the caller abort instead of waiting forever.
    public boolean tryLockWrite(String projectName, String collName, long timeoutMillis) throws InterruptedException {
        return tryAcquireWithin(Cache.getCollectionIdentifier(projectName, collName), Mode.WRITE, timeoutMillis);
    }

    public void lockRead(String projectName, String collName) throws InterruptedException {
        lockReadByName(Cache.getCollectionIdentifier(projectName, collName));
    }

    public boolean tryLockRead(String projectName, String collName, long timeoutMillis) throws InterruptedException {
        return tryAcquireWithin(Cache.getCollectionIdentifier(projectName, collName), Mode.READ, timeoutMillis);
    }

    public void releaseRead(String projectName, String collName) {
        releaseReadByName(Cache.getCollectionIdentifier(projectName, collName));
    }

    // Sorted order, so two overlapping multi-collection reads cannot deadlock. A dirty read takes no
    // lock at all and relies on FileSystem's per-file locks for read validity.
    public List<String> acquireReadLocks(boolean dirtyRead, List<String> identifiers, long timeoutMillis)
            throws InterruptedException {
        if (dirtyRead) {
            return List.of();
        }
        final var sorted = identifiers.size() == 1 ? identifiers : identifiers.stream().distinct().sorted().toList();
        final var acquired = new ArrayList<String>();
        final var deadline = deadlineFor(timeoutMillis);
        try {
            for (var identifier : sorted) {
                if (expired(deadline) || !acquireForRequest(identifier, Mode.READ, deadline)) {
                    releaseReadLocks(acquired);
                    return null;
                }
                acquired.add(identifier);
            }
        } catch (InterruptedException | RuntimeException | Error failure) {
            releaseReadLocks(acquired);
            throw failure;
        }
        return acquired;
    }

    public void releaseReadLocks(List<String> acquired) {
        for (var i = acquired.size() - 1; i >= 0; i--) {
            releaseReadByName(acquired.get(i));
        }
    }

    private String getIndexIdentifier(String projectName, String collName, String fieldName) {
        return projectName + Globals.COLL_IDENTIFIER_SEPARATOR + collName + Globals.COLL_IDENTIFIER_SEPARATOR
                + fieldName;
    }

    public void lockIndex(String projectName, String collName, String fieldName) throws InterruptedException {
        lockWrite(getIndexIdentifier(projectName, collName, fieldName));
    }

    public boolean tryLockIndex(String projectName, String collName, String fieldName) {
        return tryAcquireNow(getIndexIdentifier(projectName, collName, fieldName), Mode.WRITE);
    }

    public boolean tryLockIndex(String projectName, String collName, String fieldName, long timeoutMillis)
            throws InterruptedException {
        return tryAcquireWithin(getIndexIdentifier(projectName, collName, fieldName), Mode.WRITE, timeoutMillis);
    }

    public boolean tryLockIndexRead(String projectName, String collName, String fieldName) {
        return tryAcquireNow(getIndexIdentifier(projectName, collName, fieldName), Mode.READ);
    }

    public void releaseIndex(String projectName, String collName, String fieldName) {
        releaseWrite(getIndexIdentifier(projectName, collName, fieldName));
    }

    public void lockIndexRead(String projectName, String collName, String fieldName) throws InterruptedException {
        lockReadByName(getIndexIdentifier(projectName, collName, fieldName));
    }

    public boolean holdsIndexLock(String projectName, String collName, String fieldName) {
        final var lock = locks.get(getIndexIdentifier(projectName, collName, fieldName));
        return lock != null && (lock.getReadHoldCount() > 0 || lock.isWriteLockedByCurrentThread());
    }

    public void releaseIndexRead(String projectName, String collName, String fieldName) {
        releaseReadByName(getIndexIdentifier(projectName, collName, fieldName));
    }

    public void removeCollectionLock(String projectName, String collName) {
        evictIfUnused(Cache.getCollectionIdentifier(projectName, collName));
    }

    public void removeLock(String projectName, String collName) {
        final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        evictIfUnused(collIdentifier);
        final var indexPrefix = collIdentifier + Globals.COLL_IDENTIFIER_SEPARATOR;
        for (final var key : List.copyOf(locks.keySet())) {
            if (key.startsWith(indexPrefix)) {
                evictIfUnused(key);
            }
        }
    }

    public boolean tryLockProjectShared(String projectName, long timeoutMillis) throws InterruptedException {
        return tryAcquireWithin(projectName, Mode.READ, timeoutMillis);
    }

    public void releaseProjectShared(String projectName) {
        releaseReadByName(projectName);
    }

    public boolean tryLockProjectExclusive(String projectName, long timeoutMillis) throws InterruptedException {
        return tryAcquireWithin(projectName, Mode.WRITE, timeoutMillis);
    }

    public void releaseProjectExclusive(String projectName) {
        releaseWrite(projectName);
    }

    public void removeProjectLock(String projectName) {
        evictIfUnused(projectName);
    }

    private static void evictIfUnused(String key) {
        final var retired = new ReadTrackingLock[1];
        locks.computeIfPresent(key, (_, lock) -> {
            if (lock.isWriteLocked() || lock.hasQueuedThreads() || !lock.writeLock().tryLock()) {
                return lock;
            }
            retired[0] = lock;
            return null;
        });
        if (retired[0] != null) {
            retired[0].writeLock().unlock();
        }
    }
}
