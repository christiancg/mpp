package org.ccg.mpp.ops;

import java.lang.management.ManagementFactory;
import java.util.Locale;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.ScheduleExecutor;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.config.ServerVersion;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.conn.InFlightRequests;
import org.ccg.mpp.conn.RequestMetrics;
import org.ccg.mpp.conn.ResponseBudget;
import org.ccg.mpp.fs.ForceMetrics;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.metrics.PrometheusText;
import org.ccg.mpp.ops.debug.DebugMetrics;
import org.ccg.mpp.ops.debug.DebugSessions;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.resource.ProjectServiceCpu;
import org.ccg.mpp.ops.resource.ServiceInstances;
import org.ccg.mpp.simplejs.debug.StopKind;

public final class MetricsExposition {
    private static final double MILLIS_PER_SECOND = 1000d;
    private static final String PREFIX = "mpp_";
    private static final String OUTCOME = "outcome";
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private static final InFlightRequests inFlightRequests = IocContainer.get(InFlightRequests.class);
    private static final LiveStreams liveStreams = IocContainer.get(LiveStreams.class);
    private static final RequestMetrics requestMetrics = IocContainer.get(RequestMetrics.class);
    private static final ResponseBudget responseBudget = IocContainer.get(ResponseBudget.class);
    private static final BackgroundTaskManager backgroundTaskManager = IocContainer.get(BackgroundTaskManager.class);
    private static final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);
    private static final ScheduleExecutor scheduleExecutor = IocContainer.get(ScheduleExecutor.class);
    private static final ScriptLoad scriptLoad = IocContainer.get(ScriptLoad.class);
    private static final ScriptAdmission scriptAdmission = IocContainer.get(ScriptAdmission.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final DebugSessions debugSessions = IocContainer.get(DebugSessions.class);
    private static final DebugMetrics debugMetrics = IocContainer.get(DebugMetrics.class);
    private static final ServiceInstances serviceInstances = IocContainer.get(ServiceInstances.class);
    private static final ProjectServiceCpu serviceCpu = IocContainer.get(ProjectServiceCpu.class);
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);
    private static final String PROJECT = "project";

    private MetricsExposition() {
    }

    public static String render() {
        final var text = new PrometheusText();
        renderBuild(text);
        renderRequests(text);
        renderConnections(text);
        renderMemory(text);
        renderQueues(text);
        renderScripting(text);
        renderStorage(text);
        return text.text();
    }

    private static String name(String suffix) {
        return PREFIX + suffix;
    }

    private static void gauge(PrometheusText text, String suffix, String help, double value) {
        text.family(name(suffix), PrometheusText.GAUGE, help).sample(name(suffix), value);
    }

    private static void counter(PrometheusText text, String suffix, String help, double value) {
        text.family(name(suffix), PrometheusText.COUNTER, help).sample(name(suffix), value);
    }

    private static void renderBuild(PrometheusText text) {
        text.family(name("build_info"), PrometheusText.GAUGE,
                "The release, wire protocol version and storage format version of this server.")
                .sample(name("build_info"), 1, "version", ServerVersion.current(), "protocol_version",
                        Integer.toString(Globals.PROTOCOL_VERSION), "storage_format_version",
                        Integer.toString(Globals.STORAGE_FORMAT_VERSION));
        gauge(text, "uptime_seconds", "Seconds since the JVM started.",
                ManagementFactory.getRuntimeMXBean().getUptime() / MILLIS_PER_SECOND);
    }

    private static void renderRequests(PrometheusText text) {
        final var requests = name("requests_total");
        text.family(requests, PrometheusText.COUNTER, "Requests answered, by operation, status and error code.");
        requestMetrics.forEachCount((operation, status, code, count) -> text.sample(requests, count, "operation",
                operation, "status", status, "code", code));
        final var durations = name("request_duration_seconds");
        text.family(durations, PrometheusText.HISTOGRAM,
                "Seconds from a parsed request to its queued response, by operation; the socket write is not included.");
        requestMetrics.forEachDuration(
                (operation, histogram) -> text.histogram(durations, histogram, "operation", operation));
    }

    private static void renderConnections(PrometheusText text) {
        gauge(text, "connections", "Open client connections.", clientTracker.connectedClients());
        final var refused = name("connections_refused_total");
        text.family(refused, PrometheusText.COUNTER, "Client connections refused at accept, by reason.");
        for (final var reason : RequestMetrics.RefusalReason.values()) {
            text.sample(refused, requestMetrics.refusedCount(reason), "reason", reason.label());
        }
        gauge(text, "in_flight_requests", "Requests being served right now.", inFlightRequests.current());
        gauge(text, "live_streams", "Live entrypoint streams open on this node.", liveStreams.openStreams());
        gauge(text, "unsent_response_bytes", "Bytes of responses encoded but not yet written to their clients.",
                responseBudget.unsentBytes());
        gauge(text, "unsent_response_limit_bytes", "The maxUnsentResponseBytes budget in bytes.",
                responseBudget.limit());
    }

    private static void renderMemory(PrometheusText text) {
        gauge(text, "cache_bytes", "Modelled heap bytes the user cache holds.", cache.userCacheFootprintBytes());
        gauge(text, "cache_limit_bytes", "The cacheMaxBytes budget of the user cache in bytes (+Inf when unlimited).",
                cacheLimitBytes());
        final var heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        gauge(text, "heap_used_bytes", "JVM heap in use.", heap.getUsed());
        gauge(text, "heap_max_bytes", "JVM maximum heap.", heap.getMax());
        final var collections = name("gc_collections_total");
        text.family(collections, PrometheusText.COUNTER, "Garbage collections, by collector.");
        final var collectors = ManagementFactory.getGarbageCollectorMXBeans();
        for (final var collector : collectors) {
            text.sample(collections, Math.max(0L, collector.getCollectionCount()), "gc", collector.getName());
        }
        final var seconds = name("gc_seconds_total");
        text.family(seconds, PrometheusText.COUNTER, "Seconds spent in garbage collection, by collector.");
        for (final var collector : collectors) {
            text.sample(seconds, Math.max(0L, collector.getCollectionTime()) / MILLIS_PER_SECOND, "gc",
                    collector.getName());
        }
    }

    private static double cacheLimitBytes() {
        if (configuration.isCachingDisabled()) {
            return 0;
        }
        return configuration.isCacheUnlimited() ? Double.POSITIVE_INFINITY : configuration.getCacheMaxBytes();
    }

    private static void renderQueues(PrometheusText text) {
        final var background = name("background_queued");
        text.family(background, PrometheusText.GAUGE, "Background events waiting, by queue.")
                .sample(background, backgroundTaskManager.gatedPending(), "queue", "index")
                .sample(background, backgroundTaskManager.maintenancePending(), "queue", "maintenance")
                .sample(background, backgroundTaskManager.queuedHistory(), "queue", "history");
        final var triggers = name("trigger_runs_total");
        text.family(triggers, PrometheusText.COUNTER, "Trigger runs, by outcome.")
                .sample(triggers, triggerExecutor.getFired(), OUTCOME, "fired")
                .sample(triggers, triggerExecutor.getFailed(), OUTCOME, "failed")
                .sample(triggers, triggerExecutor.getDropped(), OUTCOME, "dropped")
                .sample(triggers, triggerExecutor.getRetried(), OUTCOME, "retried")
                .sample(triggers, triggerExecutor.getDeadLettered(), OUTCOME, "dead_lettered");
        gauge(text, "trigger_runs_queued", "Trigger runs waiting to be dispatched.", triggerExecutor.getQueued());
        final var schedules = name("schedule_runs_total");
        text.family(schedules, PrometheusText.COUNTER, "Scheduled procedure runs, by outcome.")
                .sample(schedules, scheduleExecutor.getFired(), OUTCOME, "fired")
                .sample(schedules, scheduleExecutor.getFailed(), OUTCOME, "failed")
                .sample(schedules, scheduleExecutor.getSkipped(), OUTCOME, "skipped")
                .sample(schedules, scheduleExecutor.getDropped(), OUTCOME, "dropped");
        gauge(text, "schedule_runs_queued", "Scheduled runs waiting to be dispatched.", scheduleExecutor.getQueued());
    }

    private static void renderScripting(PrometheusText text) {
        gauge(text, "scripts_running", "Scripts running on this node.", scriptLoad.current());
        counter(text, "scripts_refused_total", "Scripts refused because every script slot was taken.",
                scriptAdmission.getRefused());
        gauge(text, "in_doubt_transactions", "Distributed transactions prepared on this node and not yet resolved.",
                Tx2pcLog.preparedTransactionIds().size());
        renderDebugging(text);
        renderServices(text);
        renderQuotaRefusals(text);
    }

    private static void renderServices(PrometheusText text) {
        final var usage = serviceInstances.usageByProject();
        final var instances = name("service_instances");
        final var instanceFamily = text.family(instances, PrometheusText.GAUGE,
                "Service instances running on this node, by project.");
        usage.forEach((project, used) -> instanceFamily.sample(instances, used.instances(), PROJECT, project));
        final var memory = name("service_reserved_memory_bytes");
        final var memoryFamily = text.family(memory, PrometheusText.GAUGE,
                "Memory the running services of a project reserve on this node, by project.");
        usage.forEach((project, used) -> memoryFamily.sample(memory, used.reservedMemoryBytes(), PROJECT, project));
        final var cpu = serviceCpu.totalsByProject();
        final var instructions = name("service_instructions_total");
        final var instructionFamily = text.family(instructions, PrometheusText.COUNTER,
                "Instructions the services of a project ran on this node, by project.");
        cpu.forEach(
                (project, totals) -> instructionFamily.sample(instructions, totals.instructions(), PROJECT, project));
        final var throttled = name("service_throttled_turns_total");
        final var throttledFamily = text.family(throttled, PrometheusText.COUNTER,
                "Service turns delayed because their project was over its instruction share, by project.");
        cpu.forEach((project, totals) -> throttledFamily.sample(throttled, totals.throttledTurns(), PROJECT, project));
    }

    private static void renderQuotaRefusals(PrometheusText text) {
        final var refusals = name("quota_refused_total");
        final var family = text.family(refusals, PrometheusText.COUNTER,
                "Requests refused because a project reached one of its quotas, by quota.");
        for (final var quota : ProjectQuota.values()) {
            family.sample(refusals, quotas.refusals(quota), "quota", quota.wireName());
        }
    }

    private static void renderDebugging(PrometheusText text) {
        gauge(text, "script_debug_sessions", "Debug sessions attached through this node.",
                debugSessions.sessionCount());
        gauge(text, "script_debug_paused_runs", "Script runs a debugger keeps paused on this node.",
                debugSessions.pausedRunCount());
        final var pauses = name("script_debug_pauses_total");
        final var family = text.family(pauses, PrometheusText.COUNTER,
                "Times a debugger paused a script run on this node, by what paused it.");
        for (final var kind : StopKind.values()) {
            family.sample(pauses, debugMetrics.pauses(kind), "reason", kind.name().toLowerCase(Locale.ROOT));
        }
    }

    private static void renderStorage(PrometheusText text) {
        counter(text, "fsync_total", "Files and directories forced to the device.", ForceMetrics.count());
        counter(text, "fsync_failures_total", "Forces that failed.", ForceMetrics.failures());
        final var fsync = name("fsync_duration_seconds");
        text.family(fsync, PrometheusText.HISTOGRAM, "Seconds one force to the device took.").histogram(fsync,
                ForceMetrics.durations());
        final var stored = StoredTotals.ofEveryUserProject();
        gauge(text, "projects", "User projects.", stored.projects());
        gauge(text, "collections", "Collections across every user project.", stored.collections());
        gauge(text, "documents", "Documents across every user project, from the page rows.", stored.entries());
        gauge(text, "document_bytes", "Live document bytes across every user project, from the page rows.",
                stored.sizeBytes());
    }
}
