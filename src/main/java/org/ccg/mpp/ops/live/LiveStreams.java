package org.ccg.mpp.ops.live;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.DefinerAuthority;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;

public class LiveStreams {
    private static final long SWEEP_INTERVAL_MS = 1000L;
    private final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);
    private final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private final Logger logger = Logger.logFor(LiveStreams.class);
    private final Set<LiveStream> open = ConcurrentHashMap.newKeySet();
    private final Map<String, AtomicInteger> reservedByProject = new ConcurrentHashMap<>();
    private final AtomicInteger reserved = new AtomicInteger();
    private final AtomicLong refused = new AtomicLong();
    private final AtomicReference<ScheduledExecutorService> sweeper = new AtomicReference<>();
    private boolean stopping;

    public synchronized HttpResponse reserve(String projectName) {
        final var serverCap = configuration.intValue(ConfigKey.MAX_LIVE_STREAMS);
        final var projectCount = reservedByProject.computeIfAbsent(projectName, _ -> new AtomicInteger());
        if (stopping || serverCap == 0 || reserved.get() >= serverCap) {
            return refusal(refusalReason(serverCap));
        }
        final var projectCap = quotas.reached(projectName, ProjectQuota.LIVE_STREAMS, projectCount.get());
        if (projectCap.isPresent()) {
            return refusal("The project has the maximum number of live streams open (" + projectCap.getAsLong()
                    + "), retry shortly");
        }
        reserved.incrementAndGet();
        projectCount.incrementAndGet();
        return null;
    }

    private HttpResponse refusal(String reason) {
        refused.incrementAndGet();
        return HttpResponse.error(503, reason).withHeader("Retry-After",
                String.valueOf(Math.max(1, configuration.longValue(ConfigKey.LIVE_RETRY_MS) / 1000)));
    }

    public int openFor(String projectName) {
        final var count = reservedByProject.get(projectName);
        return count == null ? 0 : count.get();
    }

    private String refusalReason(int serverCap) {
        if (stopping) {
            return "The server is shutting down";
        }
        return serverCap == 0
                ? "Live entrypoints are turned off on this server"
                : "Too many live streams are open, retry shortly";
    }

    public synchronized void unreserve(String projectName) {
        reserved.decrementAndGet();
        reservedByProject.computeIfPresent(projectName, (_, count) -> count.decrementAndGet() <= 0 ? null : count);
    }

    LiveStream newStream(LiveStream.Origin origin) {
        return new LiveStream(origin,
                new LiveStream.Limits(configuration.longValue(ConfigKey.LIVE_HEARTBEAT_INTERVAL_MS),
                        configuration.longValue(ConfigKey.LIVE_STREAM_LIFETIME_MS),
                        configuration.sizeValue(ConfigKey.LIVE_MAX_EVENT_BYTES),
                        configuration.longValue(ConfigKey.LIVE_RETRY_MS)),
                this);
    }

    long maxEventBytes() {
        return configuration.sizeValue(ConfigKey.LIVE_MAX_EVENT_BYTES);
    }

    synchronized void opened(LiveStream stream) {
        open.add(stream);
        if (stopping) {
            stream.abort();
        }
    }

    void release(LiveStream stream) {
        final var outletId = stream.outletId();
        if (outletId != null) {
            listenManager.closeOutlet(outletId);
        }
        if (open.remove(stream)) {
            unreserve(stream.origin().projectName());
        }
    }

    public void closeAll() {
        for (final var stream : open) {
            endOrAbort(stream);
        }
    }

    public synchronized void stopAndCloseAll() {
        stopping = true;
        for (final var stream : open) {
            stream.abort();
        }
    }

    public synchronized void resume() {
        stopping = false;
    }

    private static void endOrAbort(LiveStream stream) {
        if (stream.isWriting()) {
            stream.abort();
        } else {
            stream.close();
        }
    }

    public int closeMatching(String projectName, String entrypointName) {
        var closed = 0;
        for (final var stream : open) {
            final var origin = stream.origin();
            if ((projectName == null || projectName.equals(origin.projectName()))
                    && (entrypointName == null || entrypointName.equals(origin.entrypointName()))) {
                stream.closeByOperator();
                closed++;
            }
        }
        return closed;
    }

    public Map<String, Map<String, Integer>> countsByProject() {
        final var counts = new TreeMap<String, Map<String, Integer>>();
        for (final var stream : open) {
            counts.computeIfAbsent(stream.origin().projectName(), _ -> new TreeMap<>())
                    .merge(stream.origin().entrypointName(), 1, Integer::sum);
        }
        return counts;
    }

    public int openStreams() {
        return open.size();
    }

    public int capacity() {
        return configuration.intValue(ConfigKey.MAX_LIVE_STREAMS);
    }

    public long refusedStreams() {
        return refused.get();
    }

    boolean stillCurrent(LiveStream stream) {
        final var origin = stream.origin();
        final var entrypoint = cache.getEntrypoint(origin.projectName(), origin.entrypointName());
        if (entrypoint == null || !entrypoint.isEnabled() || !entrypoint.isLive()
                || entrypoint.getVersion() != origin.entrypointVersion()
                || !origin.procedureName().equals(entrypoint.getProcedureName())) {
            return false;
        }
        final var procedure = cache.getProcedure(origin.projectName(), origin.procedureName());
        return procedure != null && procedure.isEnabled() && procedure.getVersion() == origin.procedureVersion()
                && DefinerAuthority.refusal(origin.definer(), origin.projectName(), null) == null;
    }

    public void startSweep() {
        resume();
        final var scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            final var thread = new Thread(runnable, "mpp-live-sweep");
            thread.setDaemon(true);
            return thread;
        });
        if (!sweeper.compareAndSet(null, scheduler)) {
            scheduler.shutdownNow();
            return;
        }
        scheduler.scheduleWithFixedDelay(this::sweepQuietly, SWEEP_INTERVAL_MS, SWEEP_INTERVAL_MS,
                TimeUnit.MILLISECONDS);
    }

    public void stopSweep() {
        final var running = sweeper.getAndSet(null);
        if (running != null) {
            running.shutdownNow();
        }
    }

    public int sweep() {
        final var stallMillis = configuration.longValue(ConfigKey.CLIENT_WRITE_STALL_TIMEOUT_MS);
        final var stallNanos = TimeUnit.MILLISECONDS.toNanos(stallMillis);
        var closed = 0;
        for (final var stream : open) {
            if (!stream.isClosed() && stream.stalledLongerThan(stallNanos)) {
                logger.warning("Closing a stream of live entrypoint '" + stream.origin().entrypointName()
                        + "' in project '" + stream.origin().projectName() + "': a write made no progress for "
                        + stallMillis + " ms (" + ConfigKey.CLIENT_WRITE_STALL_TIMEOUT_MS.key() + ")");
                stream.abort();
                closed++;
            }
        }
        return closed;
    }

    private void sweepQuietly() {
        try {
            sweep();
        } catch (RuntimeException e) {
            logger.error("The live stream sweep failed", e);
        }
    }
}
