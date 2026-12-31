package org.ccg.mpp.ops.resource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.DefinerAuthority;
import org.ccg.mpp.ops.ScriptRunHistory;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRecord;
import org.ccg.mpp.simplejs.ScriptService;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.simplejs.host.SecretRedaction;
import org.ccg.mpp.simplejs.host.ServiceEndpoints;
import org.ccg.mpp.simplejs.host.ServiceHostBindings;

final class ServiceInstance {
    enum State {
        STARTING, RUNNING, STOPPING, FAILED, STOPPED
    }

    private static final Logger logger = Logger.logFor(ServiceInstance.class);
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final String START = "start";
    private static final String STOP = "stop";

    private final String projectName;
    private final ResourceDefinition definition;
    private final ServiceSettings settings;
    private final ServiceEndpoints endpoints;
    private final String runId = UUID.randomUUID().toString();
    private final long createdAt = System.currentTimeMillis();
    private final SecretRedaction redaction = new SecretRedaction();
    private final AtomicBoolean aborted = new AtomicBoolean();
    private final CountDownLatch ended = new CountDownLatch(1);
    private final ReentrantLock lock = new ReentrantLock();
    private final List<ServiceCall> queued = new ArrayList<>();
    private final Set<ServiceCall> pending = Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile State state = State.STARTING;
    private ScriptService service;
    private long startedAt;
    private long failedAt;
    private String lastErrorName;
    private String lastError;
    private String refusal;
    private boolean stopHookStarted;
    private volatile long lastActivityAt = System.currentTimeMillis();

    ServiceInstance(String projectName, ResourceDefinition definition, ServiceSettings settings,
            ServiceEndpoints endpoints) {
        this.projectName = projectName;
        this.definition = definition;
        this.settings = settings;
        this.endpoints = endpoints;
    }

    String name() {
        return definition.getName();
    }

    long version() {
        return definition.getVersion();
    }

    long reservedMemoryBytes() {
        return settings.limits().turnMemoryBytes();
    }

    void start() {
        Thread.ofVirtual().name("service-" + projectName + "-" + name()).start(this::run);
        CompletableFuture.delayedExecutor(settings.startTimeoutMs(), TimeUnit.MILLISECONDS)
                .execute(this::startTimedOut);
    }

    CompletableFuture<JsonBaseElement> call(String function, JsonArray arguments, long callerDeadlineNanos) {
        final var call = new ServiceCall(function, arguments);
        lock.lock();
        try {
            final var refused = refusalOfNewCall();
            if (refused != null) {
                return CompletableFuture.failedFuture(new ScriptCallableException("Error", refused));
            }
            lastActivityAt = System.currentTimeMillis();
            if (state == State.STARTING) {
                queued.add(call);
            } else {
                pending.add(call);
                dispatch(call);
            }
        } finally {
            lock.unlock();
        }
        return withDeadline(call, timeoutMillis(callerDeadlineNanos));
    }

    void stop() {
        final ScriptService running;
        final boolean drains;
        final List<ServiceCall> unsent;
        lock.lock();
        try {
            if (state == State.STOPPING || state == State.STOPPED || state == State.FAILED) {
                return;
            }
            drains = state == State.RUNNING;
            state = State.STOPPING;
            running = service;
            unsent = takeQueued();
        } finally {
            lock.unlock();
        }
        reject(unsent, stoppedMessage());
        if (running == null) {
            aborted.set(true);
        } else if (drains) {
            CompletableFuture.delayedExecutor(settings.stopTimeoutMs(), TimeUnit.MILLISECONDS)
                    .execute(this::runStopHook);
            if (drained()) {
                runStopHook();
            }
        } else {
            abortAfterStopTimeout();
            running.end();
        }
    }

    private boolean drained() {
        lock.lock();
        try {
            return state == State.STOPPING && pending.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    private void runStopHook() {
        final ScriptService running;
        lock.lock();
        try {
            if (stopHookStarted) {
                return;
            }
            stopHookStarted = true;
            running = service;
        } finally {
            lock.unlock();
        }
        abortAfterStopTimeout();
        if (!running.exports().contains(STOP)) {
            running.end();
            return;
        }
        running.call(STOP, new JsonArray()).whenComplete((_, failure) -> {
            if (failure != null) {
                logger.warning(prefix() + " stop() failed: " + describe(failure));
            }
            running.end();
        });
    }

    private void abortAfterStopTimeout() {
        CompletableFuture.delayedExecutor(settings.stopTimeoutMs(), TimeUnit.MILLISECONDS).execute(() -> {
            if (ended.getCount() > 0) {
                aborted.set(true);
            }
        });
    }

    void abort() {
        aborted.set(true);
    }

    boolean awaitEnded(long millis) throws InterruptedException {
        return ended.await(millis, TimeUnit.MILLISECONDS);
    }

    boolean isIdle(long now) {
        lock.lock();
        try {
            return state == State.RUNNING && outstanding() == 0 && now - lastActivityAt >= settings.idleTimeoutMs();
        } finally {
            lock.unlock();
        }
    }

    boolean hasExpired(long now) {
        lock.lock();
        try {
            return state == State.STOPPED || state == State.FAILED && now - failedAt >= settings.restartBackoffMs();
        } finally {
            lock.unlock();
        }
    }

    JsonObject describe() {
        lock.lock();
        try {
            final var instance = new JsonObject();
            instance.add("state", new JsonString(state.name()));
            instance.add("startedAt", startedAt == 0 ? JsonNull.INSTANCE : new JsonNumber(startedAt));
            instance.add("pendingCallCount", new JsonNumber(outstanding()));
            instance.add("lastError", lastError == null ? JsonNull.INSTANCE : new JsonString(lastError));
            return instance;
        } finally {
            lock.unlock();
        }
    }

    private void run() {
        ScriptCallableException failure = null;
        try {
            final var definerRefusal = DefinerAuthority.refusal(definition.getDefiner(), projectName, null);
            if (definerRefusal != null) {
                final var disabled = new ScriptCallableException("Error",
                        "it was disabled because its " + definerRefusal);
                startFailed(disabled);
                DefinerAuthority.disableService(projectName, definition, definerRefusal);
                throw disabled;
            }
            final var host = ServiceHostBindings.of(projectName, definition.getDefiner(), settings.limits(),
                    this::console, redaction, aborted::get, endpoints);
            serve(simpleJs.openService(simpleJs.compile(definition.bodyString(ServiceKind.SOURCE_FIELD), false), host,
                    ProjectTurnGate.gating(projectName, settings.limits(),
                            () -> state == State.STOPPING || aborted.get())));
        } catch (ScriptCallableException thrown) {
            failure = thrown;
        } catch (RuntimeException unexpected) {
            failure = new ScriptCallableException("Error", String.valueOf(unexpected.getMessage()));
        } finally {
            finished(failure);
        }
    }

    private void serve(ScriptService opened) {
        CompletableFuture<JsonBaseElement> starting = null;
        lock.lock();
        try {
            if (state == State.STARTING) {
                service = opened;
                starting = opened.exports().contains(START)
                        ? opened.call(START, new JsonArray())
                        : CompletableFuture.completedFuture(JsonNull.INSTANCE);
            } else {
                opened.end();
            }
        } finally {
            lock.unlock();
        }
        if (starting != null) {
            starting.whenComplete((_, failure) -> {
                if (failure == null) {
                    started();
                } else {
                    startFailed(failure);
                }
            });
        }
        opened.serve();
    }

    private void started() {
        lock.lock();
        try {
            if (state != State.STARTING) {
                return;
            }
            state = State.RUNNING;
            startedAt = System.currentTimeMillis();
            for (final var call : takeQueued()) {
                if (call.isWaiting()) {
                    pending.add(call);
                    dispatch(call);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    private boolean startFailed(Throwable cause) {
        final ScriptService running;
        final List<ServiceCall> rejected;
        lock.lock();
        try {
            if (state != State.STARTING) {
                return false;
            }
            fail("failed to start", cause);
            running = service;
            rejected = takeQueued();
        } finally {
            lock.unlock();
        }
        reject(rejected, refusal);
        if (running != null) {
            running.end();
        }
        return true;
    }

    private void startTimedOut() {
        if (startFailed(new ScriptCallableException(ScriptErrorNames.TIMEOUT,
                "start() did not finish within " + settings.startTimeoutMs() + "ms"))) {
            aborted.set(true);
        }
    }

    private void finished(ScriptCallableException failure) {
        final var orphaned = new ArrayList<ServiceCall>();
        final String reason;
        final boolean clean;
        lock.lock();
        try {
            orphaned.addAll(takeQueued());
            orphaned.addAll(pending);
            pending.clear();
            switch (state) {
                case STOPPING, STOPPED -> {
                    state = State.STOPPED;
                    clean = failure == null || ScriptErrorNames.CANCELLED.equals(failure.getErrorName());
                    if (!clean) {
                        fail("failed", failure);
                        state = State.STOPPED;
                    }
                    reason = stoppedMessage();
                }
                case FAILED -> {
                    clean = false;
                    reason = refusal;
                }
                default -> {
                    fail(state == State.STARTING ? "failed to start" : "failed",
                            failure == null ? new ScriptCallableException("Error", "the service ended") : failure);
                    clean = false;
                    reason = refusal;
                }
            }
        } finally {
            lock.unlock();
        }
        reject(orphaned, reason);
        recordLifetime(clean);
        ended.countDown();
    }

    private void fail(String what, Throwable cause) {
        final var unwrapped = unwrap(cause);
        state = State.FAILED;
        failedAt = System.currentTimeMillis();
        lastErrorName = unwrapped instanceof ScriptCallableException thrown ? thrown.getErrorName() : "Error";
        lastError = describe(unwrapped);
        refusal = "resources: service '" + name() + "' " + what + ": " + lastError;
    }

    private String refusalOfNewCall() {
        return switch (state) {
            case FAILED -> refusal;
            case STOPPING, STOPPED -> stoppedMessage();
            default ->
                outstanding() >= settings.maxPendingCalls() ? "resources: service '" + name() + "' is busy" : null;
        };
    }

    private int outstanding() {
        var count = pending.size();
        for (final var call : queued) {
            if (call.isWaiting()) {
                count++;
            }
        }
        return count;
    }

    private List<ServiceCall> takeQueued() {
        final var taken = new ArrayList<>(queued);
        queued.clear();
        return taken;
    }

    private void dispatch(ServiceCall call) {
        service.call(call.function(), call.arguments()).whenComplete((value, failure) -> settle(call, value, failure));
    }

    private void settle(ServiceCall call, JsonBaseElement value, Throwable failure) {
        final boolean drainedNow;
        lock.lock();
        try {
            pending.remove(call);
            lastActivityAt = System.currentTimeMillis();
            drainedNow = state == State.STOPPING && pending.isEmpty();
        } finally {
            lock.unlock();
        }
        if (failure == null) {
            call.answer().complete(value);
        } else {
            final var cause = unwrap(failure);
            final var name = cause instanceof ScriptCallableException thrown ? thrown.getErrorName() : "Error";
            call.answer().completeExceptionally(
                    new ScriptCallableException(name, redaction.apply(String.valueOf(cause.getMessage()))));
        }
        if (drainedNow) {
            runStopHook();
        }
    }

    private CompletableFuture<JsonBaseElement> withDeadline(ServiceCall call, long timeoutMillis) {
        final var caller = new CompletableFuture<JsonBaseElement>();
        call.answer().orTimeout(timeoutMillis, TimeUnit.MILLISECONDS).whenComplete((value, failure) -> {
            if (failure == null) {
                caller.complete(value);
            } else {
                final var cause = unwrap(failure);
                caller.completeExceptionally(cause instanceof TimeoutException
                        ? new ScriptCallableException("Error", "resources: service call timed out")
                        : cause);
            }
        });
        return caller;
    }

    private long timeoutMillis(long callerDeadlineNanos) {
        final var budget = settings.callTimeoutMs();
        if (callerDeadlineNanos < 0) {
            return budget;
        }
        return Math.clamp((callerDeadlineNanos - System.nanoTime()) / 1_000_000L, 1L, budget);
    }

    private void reject(List<ServiceCall> calls, String reason) {
        for (final var call : calls) {
            call.answer().completeExceptionally(new ScriptCallableException("Error", reason));
        }
    }

    private String stoppedMessage() {
        return stoppedMessage(name());
    }

    static String stoppedMessage(String name) {
        return "resources: service '" + name + "' stopped";
    }

    private String describe(Throwable failure) {
        final var cause = unwrap(failure);
        final var text = cause instanceof ScriptCallableException thrown
                ? thrown.getErrorName() + ": " + thrown.getMessage()
                : String.valueOf(cause.getMessage());
        return redaction.apply(text);
    }

    private static Throwable unwrap(Throwable failure) {
        return failure instanceof CompletionException wrapped && wrapped.getCause() != null
                ? wrapped.getCause()
                : failure;
    }

    private void console(String line) {
        logger.info(prefix() + " " + line);
    }

    private String prefix() {
        return "SERVICE name=" + name() + " project=" + projectName + " runId=" + runId;
    }

    private void recordLifetime(boolean clean) {
        final var durationMs = System.currentTimeMillis() - createdAt;
        final var line = prefix() + " durationMs=" + durationMs;
        if (clean) {
            logger.info(line + ScriptRunRecord.logged(ScriptRunRecord.OUTCOME_OK, null));
        } else {
            logger.warning(line + ScriptRunRecord.logged(ScriptRunRecord.OUTCOME_ERROR, lastError));
        }
        final var definer = definition.getDefiner();
        ScriptRunHistory.record(new ScriptRunRecord(runId, ScriptRunKind.SERVICE, projectName, name(), null, null, null,
                definer, definer, createdAt, durationMs, 1,
                clean ? ScriptRunRecord.OUTCOME_OK : ScriptRunRecord.OUTCOME_ERROR, clean ? null : lastErrorName,
                clean ? null : lastError, null, null, null, false));
    }
}
