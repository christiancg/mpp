package org.ccg.mpp.ops.resource;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.ccg.mpp.config.Globals;

public class ProjectServiceCpu {
    private static final int BUCKETS = (int) TimeUnit.MILLISECONDS.toSeconds(Globals.SERVICE_CPU_WINDOW_MS);
    private static final long SECOND_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final LongSupplier nanoClock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public ProjectServiceCpu() {
        this(System::nanoTime);
    }

    public ProjectServiceCpu(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    public final class Window {
        private final long[] counts = new long[BUCKETS];
        private final long[] seconds = new long[BUCKETS];
        private long instructionsTotal;
        private long throttledTurns;

        private Window() {
            Arrays.fill(seconds, Long.MIN_VALUE);
        }

        public void turnEnded(long instructions) {
            if (instructions > 0L) {
                add(Math.floorDiv(nanoClock.getAsLong(), SECOND_NANOS), instructions);
            }
        }

        public long pauseNanos(long instructionsPerSecond) {
            final var now = nanoClock.getAsLong();
            return pauseNanos(now, Math.floorDiv(now, SECOND_NANOS), saturatedBudget(instructionsPerSecond));
        }

        private synchronized void add(long second, long instructions) {
            final var slot = (int) Math.floorMod(second, (long) BUCKETS);
            if (seconds[slot] != second) {
                seconds[slot] = second;
                counts[slot] = 0L;
            }
            counts[slot] += instructions;
            instructionsTotal += instructions;
        }

        private synchronized long used(long second) {
            var used = 0L;
            for (var slot = 0; slot < BUCKETS; slot++) {
                if (seconds[slot] > second - BUCKETS) {
                    used += counts[slot];
                }
            }
            return used;
        }

        private synchronized long pauseNanos(long now, long second, long budget) {
            if (used(second) < budget) {
                return 0L;
            }
            var oldest = Long.MAX_VALUE;
            for (var slot = 0; slot < BUCKETS; slot++) {
                if (seconds[slot] > second - BUCKETS) {
                    oldest = Math.min(oldest, seconds[slot]);
                }
            }
            return Math.max(1L, (oldest + BUCKETS) * SECOND_NANOS - now);
        }

        public synchronized void throttled() {
            throttledTurns++;
        }

        private synchronized long instructionsTotal() {
            return instructionsTotal;
        }

        private synchronized long throttledTurns() {
            return throttledTurns;
        }
    }

    public long recentPerSecond(String projectName) {
        final var window = windows.get(projectName);
        if (window == null) {
            return 0L;
        }
        final var now = nanoClock.getAsLong();
        return window.used(Math.floorDiv(now, SECOND_NANOS)) / BUCKETS;
    }

    public void forgetProject(String projectName) {
        windows.remove(projectName);
    }

    public record Totals(long instructions, long throttledTurns) {
    }

    public Map<String, Totals> totalsByProject() {
        final var totals = new TreeMap<String, Totals>();
        windows.forEach((project, window) -> totals.put(project,
                new Totals(window.instructionsTotal(), window.throttledTurns())));
        return totals;
    }

    public Window windowOf(String projectName) {
        return windows.computeIfAbsent(projectName, _ -> new Window());
    }

    private static long saturatedBudget(long instructionsPerSecond) {
        return instructionsPerSecond > Long.MAX_VALUE / BUCKETS ? Long.MAX_VALUE : instructionsPerSecond * BUCKETS;
    }
}
