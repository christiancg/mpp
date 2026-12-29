package org.ccg.mpp.ops;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.ccg.mpp.simplejs.debug.DebugPort;

public final class ScriptRun {
    private final String runId = UUID.randomUUID().toString();
    private final ScriptRunKind kind;
    private final String project;
    private final String name;
    private final String username;
    private final UUID clientId;
    private final long startedAt = System.currentTimeMillis();
    private final Thread thread = Thread.currentThread();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final DebugPort debugPort = new DebugPort();
    private volatile String procedure;
    private volatile boolean failed;
    private volatile BooleanSupplier locksHeld = () -> false;

    ScriptRun(ScriptRunKind kind, String project, String name, String username, UUID clientId) {
        this.kind = kind;
        this.project = project;
        this.name = name;
        this.username = username;
        this.clientId = clientId;
    }

    public String runId() {
        return runId;
    }

    public ScriptRunKind kind() {
        return kind;
    }

    public String project() {
        return project;
    }

    public String name() {
        return name;
    }

    public String username() {
        return username;
    }

    public UUID clientId() {
        return clientId;
    }

    public long startedAt() {
        return startedAt;
    }

    public Thread thread() {
        return thread;
    }

    public DebugPort debugPort() {
        return debugPort;
    }

    public void reportsLocksFrom(BooleanSupplier source) {
        locksHeld = source;
    }

    public boolean holdsLocks() {
        return kind == ScriptRunKind.BEFORE_TRIGGER || locksHeld.getAsBoolean();
    }

    public String procedure() {
        return procedure;
    }

    public void runsProcedure(String procedureName) {
        this.procedure = procedureName;
    }

    public boolean failed() {
        return failed;
    }

    public void noteFailure(boolean failure) {
        this.failed = failure;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public void cancel() {
        cancelled.set(true);
        LockSupport.unpark(thread);
    }
}
