package org.ccg.mpp.ops;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;

public class ScriptAdmission {
    public static final String SCOPE_NODE = "node";
    public static final String SCOPE_USER = "user";
    public static final String SCOPE_PROJECT = "project";
    private static final Configuration configuration = Configuration.getInstance();
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);

    private volatile int capacity;
    private volatile long waitMs;
    private volatile Semaphore permits;
    private volatile int perUserCapacity;
    private volatile int perProjectCapacity;
    private final ConcurrentHashMap<String, SlicePool> userPermits = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SlicePool> projectPermits = new ConcurrentHashMap<>();
    private final AtomicLong rejected = new AtomicLong();
    private final AtomicLong rejectedPerUser = new AtomicLong();
    private final AtomicLong rejectedPerProject = new AtomicLong();
    private final AtomicLong waited = new AtomicLong();

    public ScriptAdmission() {
        this(configuration.getMaxConcurrentScripts(), configuration.getScriptQueueWaitMs());
        this.perUserCapacity = configuration.getMaxConcurrentScriptsPerUser();
        this.perProjectCapacity = configuration.getMaxConcurrentScriptsPerProject();
    }

    public ScriptAdmission(int capacity, long waitMs) {
        this.capacity = capacity;
        this.waitMs = waitMs;
        this.permits = capacity > 0 ? new Semaphore(capacity, true) : null;
    }

    private enum Slot {
        NONE, SHARED, RESERVED
    }

    private static final class ResizableSemaphore extends Semaphore {
        private ResizableSemaphore(int permits) {
            super(permits, true);
        }

        private void shrink(int by) {
            reducePermits(by);
        }
    }

    private static final class SlicePool {
        private final ResizableSemaphore shared;
        private final Semaphore reserved;
        private final int reservedCapacity;
        private int sharedCapacity;
        private boolean reserveOpen;
        private int users;

        private SlicePool(int sharedCapacity, int reservedCapacity, boolean reserveOpen) {
            this.sharedCapacity = sharedCapacity;
            this.reservedCapacity = reservedCapacity;
            this.shared = new ResizableSemaphore(sharedCapacity);
            this.reserved = reservedCapacity > 0 ? new Semaphore(reservedCapacity, true) : null;
            this.reserveOpen = reserveOpen;
        }

        SlicePool resizedTo(int limit) {
            reserveOpen = reserved != null && limit >= 2;
            final var target = Math.max(0, limit - (reserveOpen ? reservedCapacity : reservedInUse()));
            if (target > sharedCapacity) {
                shared.release(target - sharedCapacity);
            } else if (target < sharedCapacity) {
                shared.shrink(sharedCapacity - target);
            }
            sharedCapacity = target;
            return this;
        }

        static SlicePool forUser(int limit) {
            return new SlicePool(limit, 0, false);
        }

        static SlicePool forProject(int limit) {
            final var open = limit >= 2;
            return new SlicePool(open ? limit - 1 : limit, 1, open);
        }

        Slot take(boolean privileged) {
            if (shared.tryAcquire()) {
                return Slot.SHARED;
            }
            if (privileged && reserveOpen && reserved.tryAcquire()) {
                return Slot.RESERVED;
            }
            return Slot.NONE;
        }

        private int reservedInUse() {
            return reserved == null ? 0 : reservedCapacity - reserved.availablePermits();
        }

        void give(Slot slot) {
            if (slot == Slot.RESERVED) {
                reserved.release();
                if (!reserveOpen) {
                    shared.release();
                    sharedCapacity++;
                }
            } else if (slot == Slot.SHARED) {
                shared.release();
            }
        }

        int inUse() {
            return sharedCapacity - shared.availablePermits()
                    + (reserved == null ? 0 : reservedCapacity - reserved.availablePermits());
        }

        boolean idle() {
            return users == 0 && shared.availablePermits() == sharedCapacity && !shared.hasQueuedThreads()
                    && (reserved == null
                            || reserved.availablePermits() == reservedCapacity && !reserved.hasQueuedThreads());
        }
    }

    private record Slice(SlicePool pool, Slot slot) {
        static final Slice UNLIMITED = new Slice(null, Slot.SHARED);
        static final Slice REFUSED = new Slice(null, Slot.NONE);

        boolean taken() {
            return slot != Slot.NONE;
        }
    }

    public sealed interface Admission permits Permit, Refusal {
    }

    public record Refusal(String scope) implements Admission {
    }

    public final class Permit implements Admission, AutoCloseable {
        private final String username;
        private final String project;
        private final boolean nodeWide;
        private final Slice userSlice;
        private final Slice projectSlice;
        private boolean closed;

        private Permit(String username, String project, boolean nodeWide, Slice userSlice, Slice projectSlice) {
            this.username = username;
            this.project = project;
            this.nodeWide = nodeWide;
            this.userSlice = userSlice;
            this.projectSlice = projectSlice;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            giveBack(projectPermits, project, projectSlice);
            giveBack(userPermits, username, userSlice);
            if (nodeWide) {
                release();
            }
        }
    }

    public Admission acquire(String username, String project, boolean privileged) {
        return switch (acquireSlices(username, project, privileged)) {
            case Refusal refusal -> refusal;
            case Permit slices -> withNodePermit(slices);
        };
    }

    private Admission withNodePermit(Permit slices) {
        if (!tryAcquire()) {
            slices.close();
            return new Refusal(SCOPE_NODE);
        }
        return new Permit(slices.username, slices.project, permits != null, slices.userSlice, slices.projectSlice);
    }

    public Admission acquireSlices(String username, String project) {
        return acquireSlices(username, project, false);
    }

    private Admission acquireSlices(String username, String project, boolean privileged) {
        final var userSlice = take(userPermits, username, perUserCapacity, false, privileged);
        if (!userSlice.taken()) {
            rejectedPerUser.incrementAndGet();
            return new Refusal(SCOPE_USER);
        }
        final var projectSlice = take(projectPermits, project, projectLimit(project), true, privileged);
        if (!projectSlice.taken()) {
            giveBack(userPermits, username, userSlice);
            rejectedPerProject.incrementAndGet();
            return new Refusal(SCOPE_PROJECT);
        }
        return new Permit(username, project, false, userSlice, projectSlice);
    }

    public Admission acquireSlicesWithin(String username, String project, long waitMillis) {
        final var deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, waitMillis));
        final var userSlice = waitFor(userPermits, username, perUserCapacity, false, deadline);
        if (!userSlice.taken()) {
            rejectedPerUser.incrementAndGet();
            return new Refusal(SCOPE_USER);
        }
        final var projectSlice = waitFor(projectPermits, project, projectLimit(project), true, deadline);
        if (!projectSlice.taken()) {
            giveBack(userPermits, username, userSlice);
            rejectedPerProject.incrementAndGet();
            return new Refusal(SCOPE_PROJECT);
        }
        return new Permit(username, project, false, userSlice, projectSlice);
    }

    private int projectLimit(String project) {
        final var override = quotas.overrideOf(project, ProjectQuota.CONCURRENT_SCRIPTS);
        return override.isPresent() ? (int) override.getAsLong() : perProjectCapacity;
    }

    private static SlicePool newPool(int limit, boolean project) {
        return project ? SlicePool.forProject(limit) : SlicePool.forUser(limit);
    }

    private static Slice take(ConcurrentHashMap<String, SlicePool> pools, String key, int limit, boolean project,
            boolean privileged) {
        if (limit <= 0 || key == null) {
            return Slice.UNLIMITED;
        }
        final var taken = new Slice[]{Slice.REFUSED};
        pools.compute(key, (_, mapped) -> {
            final var pool = mapped == null ? newPool(limit, project) : mapped.resizedTo(limit);
            final var slot = pool.take(privileged);
            if (slot != Slot.NONE) {
                pool.users++;
                taken[0] = new Slice(pool, slot);
            }
            return pool.users == 0 ? null : pool;
        });
        return taken[0];
    }

    private static Slice waitFor(ConcurrentHashMap<String, SlicePool> pools, String key, int limit, boolean project,
            long deadlineNanos) {
        if (limit <= 0 || key == null) {
            return Slice.UNLIMITED;
        }
        final var entered = new Slice[1];
        pools.compute(key, (_, mapped) -> {
            final var pool = mapped == null ? newPool(limit, project) : mapped.resizedTo(limit);
            pool.users++;
            entered[0] = new Slice(pool, pool.take(false));
            return pool;
        });
        final var pool = entered[0].pool();
        if (entered[0].taken()) {
            return entered[0];
        }
        var acquired = false;
        try {
            acquired = pool.shared.tryAcquire(Math.max(0L, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (acquired) {
            return new Slice(pool, Slot.SHARED);
        }
        leave(pools, key, pool, Slot.NONE);
        return Slice.REFUSED;
    }

    private static void giveBack(ConcurrentHashMap<String, SlicePool> pools, String key, Slice slice) {
        if (slice.pool() != null) {
            leave(pools, key, slice.pool(), slice.slot());
        }
    }

    private static void leave(ConcurrentHashMap<String, SlicePool> pools, String key, SlicePool pool, Slot slot) {
        final var left = new boolean[1];
        pools.computeIfPresent(key, (_, mapped) -> {
            if (mapped != pool) {
                return mapped;
            }
            pool.give(slot);
            pool.users--;
            left[0] = true;
            return pool.idle() ? null : pool;
        });
        if (!left[0]) {
            pool.give(slot);
        }
    }

    public boolean tryAcquire() {
        final var pool = permits;
        if (pool == null) {
            return true;
        }
        if (pool.tryAcquire()) {
            return true;
        }
        try {
            if (pool.tryAcquire(waitMs, TimeUnit.MILLISECONDS)) {
                waited.incrementAndGet();
                return true;
            }
            rejected.incrementAndGet();
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public void reconfigure(int newCapacity, long newWaitMs) {
        reconfigure(newCapacity, newWaitMs, 0, 0);
    }

    public void reconfigure(int newCapacity, long newWaitMs, int newPerUserCapacity, int newPerProjectCapacity) {
        capacity = newCapacity;
        waitMs = newWaitMs;
        permits = newCapacity > 0 ? new Semaphore(newCapacity, true) : null;
        perUserCapacity = newPerUserCapacity;
        perProjectCapacity = newPerProjectCapacity;
        userPermits.clear();
        projectPermits.clear();
        rejected.set(0L);
        rejectedPerUser.set(0L);
        rejectedPerProject.set(0L);
        waited.set(0L);
    }

    public void release() {
        final var pool = permits;
        if (pool != null) {
            pool.release();
        }
    }

    public int available() {
        final var pool = permits;
        return pool == null ? 0 : pool.availablePermits();
    }

    public int capacity() {
        return capacity;
    }

    public long queueWaitMs() {
        return waitMs;
    }

    public int projectSlicesInUse(String project) {
        final var pool = projectPermits.get(project);
        return pool == null ? 0 : Math.max(0, pool.inUse());
    }

    public int tenantPools() {
        return userPermits.size() + projectPermits.size();
    }

    public long getRejected() {
        return rejected.get();
    }

    public long getWaited() {
        return waited.get();
    }

    public int perUserCapacity() {
        return perUserCapacity;
    }

    public int perProjectCapacity() {
        return perProjectCapacity;
    }

    public long getRejectedPerUser() {
        return rejectedPerUser.get();
    }

    public long getRejectedPerProject() {
        return rejectedPerProject.get();
    }
}
