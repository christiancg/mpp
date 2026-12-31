package org.ccg.mpp.ops.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.cluster.DebugSessionRelay;
import org.ccg.mpp.cluster.msg.DebugSessionDescriptor;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.EncodedJson;
import org.ccg.mpp.ejson.internal.Utf8Encoder;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.ScriptRun;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRegistry;
import org.ccg.mpp.ops.resp.DebugEventResponse;
import org.ccg.mpp.ops.resp.DebugSessionEndedResponse;

public class DebugSessions {
    private final Logger logger = Logger.logFor(DebugSessions.class);
    private final Configuration configuration = Configuration.getInstance();
    private final ScriptRunRegistry registry = IocContainer.get(ScriptRunRegistry.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final DebugSessionRelay relay = IocContainer.get(DebugSessionRelay.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final List<DebugSession> ordered = new CopyOnWriteArrayList<>();
    private final Map<String, DebugSession> byId = new ConcurrentHashMap<>();
    private final ReentrantLock leaseKeeperLock = new ReentrantLock();
    private Thread leaseKeeper;

    public DebugSessions() {
        registry.observe(this::offer, this::departed);
    }

    DebugSession attachLocal(UUID clientId, String username, String project, Set<ScriptRunKind> kinds,
            boolean pauseOnThrow) {
        final var identity = new DebugSession.Identity(UUID.randomUUID().toString(), clientId, null, username, project);
        final var holder = new DebugSession[1];
        final var session = new DebugSession(identity, kinds, pauseOnThrow, maxPausedRuns(),
                frame -> push(clientId, frame), () -> end(holder[0]));
        holder[0] = session;
        register(session);
        return session;
    }

    int localSessionCount() {
        return (int) ordered.stream().filter(DebugSession::isLocal).count();
    }

    DebugSession ownedBy(String sessionId, UUID clientId) {
        final var session = sessionId == null ? null : byId.get(sessionId);
        return session != null && session.isLocal() && session.identity().clientId().equals(clientId) ? session : null;
    }

    DebugSession mirror(String sessionId) {
        final var session = sessionId == null ? null : byId.get(sessionId);
        return session != null && !session.isLocal() ? session : null;
    }

    List<String> share(DebugSession session) {
        return relay.sync(DebugDescriptors.of(session, relay.selfAddress(), false));
    }

    DebugSessionRelay relay() {
        return relay;
    }

    void end(DebugSession session) {
        if (session == null || !byId.remove(session.id(), session)) {
            return;
        }
        ordered.remove(session);
        session.end();
        if (session.isLocal() && relay.clustered()) {
            relay.sync(DebugDescriptors.of(session, relay.selfAddress(), true));
        }
    }

    public void endAllForClient(UUID clientId) {
        for (final var session : ordered) {
            if (session.isLocal() && session.identity().clientId().equals(clientId)) {
                end(session);
            }
        }
    }

    public void markDelivered(UUID subscriptionId) {
        final var session = byId.get(subscriptionId.toString());
        if (session != null) {
            session.openEvents();
        }
    }

    public void endAll() {
        for (final var session : ordered) {
            if (session.isLocal()) {
                push(session.identity().clientId(), eJson.toJson(new DebugSessionEndedResponse(session.id())));
            }
            end(session);
        }
    }

    public int sessionCount() {
        return localSessionCount();
    }

    public int pausedRunCount() {
        return ordered.stream().mapToInt(DebugSession::pausedRuns).sum();
    }

    public boolean applyMirror(DebugSessionDescriptor descriptor) {
        final var accepted = DebugDescriptors.validate(descriptor);
        if (accepted == null) {
            logger.warning("Refused a debug session from a peer: it breaks the debug session limits");
            return false;
        }
        final var existing = byId.get(descriptor.getSessionId());
        if (descriptor.isDetached()) {
            if (existing != null && !existing.isLocal()) {
                end(existing);
            }
            return true;
        }
        final var session = existing != null ? existing : createMirror(descriptor);
        if (session.isLocal()) {
            return true;
        }
        session.replaceAll(accepted.kinds(), descriptor.isPauseOnThrow(), accepted.breakpoints());
        session.renewLease(System.currentTimeMillis() + Globals.DEBUG_SESSION_LEASE_MS);
        if (existing == null) {
            offerRunning(session);
        }
        return true;
    }

    public boolean relayFromPeer(String sessionId, String frameJson, String address) {
        final var session = sessionId == null ? null : byId.get(sessionId);
        if (session == null || !session.isLocal()) {
            return false;
        }
        final var frame = eJson.fromJson(frameJson, JsonObject.class);
        final var event = textOf(frame, "event");
        if (DebugEventResponse.STOPPED.equals(event)) {
            session.noteRemoteRun(textOf(frame, "runId"), address);
        } else if (DebugEventResponse.ENDED.equals(event) || DebugEventResponse.RELEASED.equals(event)) {
            session.forgetRemoteRun(textOf(frame, "runId"));
        }
        session.publishRaw(frameJson);
        return true;
    }

    private static String textOf(JsonObject frame, String field) {
        final var value = frame.get(field);
        return value != null && value.isJsonString() ? value.asJsonString().getValue() : null;
    }

    private DebugSession createMirror(DebugSessionDescriptor descriptor) {
        final var identity = new DebugSession.Identity(descriptor.getSessionId(), null, descriptor.getOrigin(),
                descriptor.getUsername(), descriptor.getProject());
        final var holder = new DebugSession[1];
        final var session = new DebugSession(identity, Set.of(), descriptor.isPauseOnThrow(), maxPausedRuns(),
                frame -> relay.sendEvent(descriptor.getOrigin(), descriptor.getSessionId(), frame),
                () -> end(holder[0]));
        holder[0] = session;
        register(session);
        return session;
    }

    private void register(DebugSession session) {
        byId.put(session.id(), session);
        ordered.add(session);
        ensureLeaseKeeper();
    }

    void offerRunning(DebugSession session) {
        for (final var run : registry.list()) {
            if (run.debugPort().controller() == null && session.matches(run)
                    && DebugAuthority.mayDebug(session.username(), run)) {
                attach(session, run);
            }
        }
    }

    private void offer(ScriptRun run) {
        if (ordered.isEmpty() || !configuration.booleanValue(ConfigKey.SCRIPT_DEBUG_ENABLED)) {
            return;
        }
        for (final var session : ordered) {
            if (session.matches(run) && DebugAuthority.mayDebug(session.username(), run)) {
                attach(session, run);
                return;
            }
        }
    }

    private void attach(DebugSession session, ScriptRun run) {
        final var controller = new RunDebugController(session, run, relay.selfNodeId(),
                configuration.longValue(ConfigKey.SCRIPT_DEBUG_MAX_PAUSE_MS));
        if (run.debugPort().attach(controller)) {
            session.track(controller);
        }
    }

    private void departed(ScriptRun run) {
        if (run.debugPort().controller() instanceof RunDebugController controller) {
            controller.ended();
            controller.release();
        }
    }

    private int maxPausedRuns() {
        return configuration.intValue(ConfigKey.MAX_PAUSED_RUNS_PER_DEBUG_SESSION);
    }

    private boolean push(UUID clientId, String frameJson) {
        final var outbound = clientTracker.getOutbound(clientId);
        final var writerLock = clientTracker.getWriterLock(clientId);
        if (outbound == null || writerLock == null) {
            return false;
        }
        writerLock.lock();
        try {
            return outbound.offer(EncodedJson.of(Utf8Encoder.encode(frameJson)));
        } finally {
            writerLock.unlock();
        }
    }

    private void ensureLeaseKeeper() {
        leaseKeeperLock.lock();
        try {
            if (leaseKeeper == null) {
                leaseKeeper = Thread.ofVirtual().name("debug-session-leases").start(this::keepLeases);
            }
        } finally {
            leaseKeeperLock.unlock();
        }
    }

    private boolean retireWhenIdle() {
        leaseKeeperLock.lock();
        try {
            if (!ordered.isEmpty()) {
                return false;
            }
            leaseKeeper = null;
            return true;
        } finally {
            leaseKeeperLock.unlock();
        }
    }

    private void keepLeases() {
        while (!retireAfterOneLeaseRound()) {
            final var now = System.currentTimeMillis();
            for (final var session : new ArrayList<>(ordered)) {
                if (!session.isLocal() && session.leaseExpired(now)) {
                    end(session);
                } else if (session.isLocal() && relay.clustered()) {
                    share(session);
                }
            }
        }
    }

    private boolean retireAfterOneLeaseRound() {
        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(Globals.DEBUG_SESSION_LEASE_MS / 3));
        return retireWhenIdle();
    }
}
