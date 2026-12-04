package org.ccg.mpp.ops;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class ScriptRunRegistry {
    private final ConcurrentHashMap<String, ScriptRun> runs = new ConcurrentHashMap<>();
    private final AtomicInteger active = new AtomicInteger();
    private final AtomicLong cancelled = new AtomicLong();
    private volatile Consumer<ScriptRun> registrations = _ -> {
    };
    private volatile Consumer<ScriptRun> departures = _ -> {
    };

    public void observe(Consumer<ScriptRun> onRegister, Consumer<ScriptRun> onUnregister) {
        registrations = onRegister;
        departures = onUnregister;
    }

    public ScriptRun register(ScriptRunKind kind, String project, String name, String username, UUID clientId) {
        final var run = new ScriptRun(kind, project, name, username, clientId);
        runs.put(run.runId(), run);
        active.incrementAndGet();
        registrations.accept(run);
        return run;
    }

    public void unregister(String runId) {
        if (runId != null) {
            final var removed = runs.remove(runId);
            if (removed != null) {
                active.decrementAndGet();
                departures.accept(removed);
            }
        }
    }

    public boolean cancel(String runId) {
        if (runId == null) {
            return false;
        }
        final var run = runs.get(runId);
        if (run == null) {
            return false;
        }
        run.cancel();
        cancelled.incrementAndGet();
        return true;
    }

    public List<ScriptRun> list() {
        return List.copyOf(runs.values());
    }

    public int size() {
        return active.get();
    }

    public long getCancelled() {
        return cancelled.get();
    }
}
