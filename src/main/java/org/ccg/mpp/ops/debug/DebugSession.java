package org.ccg.mpp.ops.debug;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ScriptRun;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.debug.BreakpointSpec;
import org.ccg.mpp.simplejs.debug.BreakpointTable;

public final class DebugSession {
    private static final EJson EJSON = IocContainer.get(EJson.class);
    public record Identity(String id, UUID clientId, String origin, String username, String project) {
    }

    private final Identity identity;
    private final int maxPausedRuns;
    private final DebugEventDispatcher events;
    private final Map<String, List<BreakpointSpec>> specs = new ConcurrentHashMap<>();
    private final AtomicInteger breakpointIds = new AtomicInteger();
    private final AtomicInteger pausedRuns = new AtomicInteger();
    private final AtomicLong generation = new AtomicLong();
    private final Map<String, RunDebugController> controllers = new ConcurrentHashMap<>();
    private final Map<String, String> remoteRuns = new ConcurrentHashMap<>();
    private volatile Set<ScriptRunKind> kinds;
    private volatile boolean pauseOnThrow;
    private volatile boolean pauseRequested;
    private volatile boolean ended;
    private volatile BreakpointTable table = BreakpointTable.empty();
    private volatile long leaseExpiresAtMillis = Long.MAX_VALUE;

    DebugSession(Identity identity, Set<ScriptRunKind> kinds, boolean pauseOnThrow, int maxPausedRuns,
            DebugEventSink sink, Runnable onSinkFailure) {
        this.identity = identity;
        this.kinds = Set.copyOf(kinds);
        this.pauseOnThrow = pauseOnThrow;
        this.maxPausedRuns = maxPausedRuns;
        this.events = new DebugEventDispatcher(identity.id(), sink, identity.origin() != null, onSinkFailure);
    }

    public String id() {
        return identity.id();
    }

    public Identity identity() {
        return identity;
    }

    public boolean isLocal() {
        return identity.origin() == null;
    }

    String project() {
        return identity.project();
    }

    String username() {
        return identity.username();
    }

    public Set<ScriptRunKind> kinds() {
        return kinds;
    }

    public boolean pauseOnThrow() {
        return pauseOnThrow;
    }

    void configure(Set<ScriptRunKind> nextKinds, Boolean nextPauseOnThrow) {
        if (nextKinds != null) {
            kinds = Set.copyOf(nextKinds);
        }
        if (nextPauseOnThrow != null) {
            pauseOnThrow = nextPauseOnThrow;
        }
        generation.incrementAndGet();
    }

    BreakpointTable breakpoints() {
        return table;
    }

    public Map<String, List<BreakpointSpec>> breakpointSpecs() {
        return new HashMap<>(specs);
    }

    int nextBreakpointId() {
        return breakpointIds.incrementAndGet();
    }

    synchronized boolean setScriptBreakpoints(String module, List<BreakpointSpec> moduleSpecs, int maxScripts) {
        if (!moduleSpecs.isEmpty() && !specs.containsKey(module) && scriptModules() >= maxScripts) {
            return false;
        }
        setBreakpoints(module, moduleSpecs);
        return true;
    }

    private long scriptModules() {
        return specs.keySet().stream().filter(BreakpointTable::isScriptModule).count();
    }

    void setBreakpoints(String module, List<BreakpointSpec> moduleSpecs) {
        if (moduleSpecs.isEmpty()) {
            specs.remove(module);
        } else {
            specs.put(module, List.copyOf(moduleSpecs));
        }
        table = BreakpointTable.of(specs);
        generation.incrementAndGet();
    }

    void replaceAll(Set<ScriptRunKind> nextKinds, boolean nextPauseOnThrow, Map<String, List<BreakpointSpec>> next) {
        kinds = Set.copyOf(nextKinds);
        pauseOnThrow = nextPauseOnThrow;
        specs.clear();
        specs.putAll(next);
        table = BreakpointTable.of(specs);
    }

    public long generation() {
        return generation.get();
    }

    boolean pauseRequested() {
        return pauseRequested;
    }

    void requestPause() {
        pauseRequested = true;
    }

    void clearPauseRequest() {
        pauseRequested = false;
    }

    boolean tryHoldPause() {
        while (true) {
            final var current = pausedRuns.get();
            if (current >= maxPausedRuns) {
                return false;
            }
            if (pausedRuns.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    void releasePause() {
        pausedRuns.decrementAndGet();
    }

    int pausedRuns() {
        return pausedRuns.get();
    }

    void publish(OperationResponse event) {
        events.publish(EJSON.toJson(event));
    }

    void publishRaw(String frameJson) {
        events.publish(frameJson);
    }

    void openEvents() {
        events.open();
    }

    boolean isEnded() {
        return ended;
    }

    void end() {
        ended = true;
        events.close();
        for (final var controller : controllers.values()) {
            controller.release();
        }
        controllers.clear();
    }

    boolean matches(ScriptRun run) {
        return !ended && identity.project().equals(run.project()) && (kinds.isEmpty() || kinds.contains(run.kind()));
    }

    void track(RunDebugController controller) {
        controllers.put(controller.run().runId(), controller);
    }

    void forget(RunDebugController controller) {
        controllers.remove(controller.run().runId(), controller);
    }

    RunDebugController controller(String runId) {
        return controllers.get(runId);
    }

    void noteRemoteRun(String runId, String address) {
        remoteRuns.put(runId, address);
    }

    void forgetRemoteRun(String runId) {
        remoteRuns.remove(runId);
    }

    String remoteAddress(String runId) {
        return remoteRuns.get(runId);
    }

    void renewLease(long untilMillis) {
        leaseExpiresAtMillis = untilMillis;
    }

    boolean leaseExpired(long nowMillis) {
        return nowMillis >= leaseExpiresAtMillis;
    }
}
