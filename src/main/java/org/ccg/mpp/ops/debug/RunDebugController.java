package org.ccg.mpp.ops.debug;

import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ScriptRun;
import org.ccg.mpp.ops.ScriptRunRecord;
import org.ccg.mpp.ops.resp.DebugConditionStoppedEvent;
import org.ccg.mpp.ops.resp.DebugEndedEvent;
import org.ccg.mpp.ops.resp.DebugEventResponse;
import org.ccg.mpp.ops.resp.DebugExceptionStoppedEvent;
import org.ccg.mpp.ops.resp.DebugOutputEvent;
import org.ccg.mpp.ops.resp.DebugReleasedEvent;
import org.ccg.mpp.ops.resp.DebugStoppedEvent;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.debug.BreakpointTable;
import org.ccg.mpp.simplejs.debug.DebugController;
import org.ccg.mpp.simplejs.debug.PausedRun;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.debug.StopKind;

final class RunDebugController implements DebugController {
    private static final DebugMetrics metrics = IocContainer.get(DebugMetrics.class);
    private final DebugSession session;
    private final ScriptRun run;
    private final String node;
    private final long maxPauseMs;
    private final LinkedBlockingQueue<DebugCommand> commands = new LinkedBlockingQueue<>();
    private final ReentrantLock pauseLock = new ReentrantLock();
    private PausedRun paused;
    private volatile boolean stopped;
    private volatile boolean pauseRequested;

    RunDebugController(DebugSession session, ScriptRun run, String node, long maxPauseMs) {
        this.session = session;
        this.run = run;
        this.node = node;
        this.maxPauseMs = maxPauseMs;
    }

    ScriptRun run() {
        return run;
    }

    @Override
    public BreakpointTable breakpoints() {
        return session.breakpoints();
    }

    @Override
    public boolean pauseOnThrow() {
        return session.pauseOnThrow();
    }

    @Override
    public boolean pauseRequested() {
        return pauseRequested || session.pauseRequested();
    }

    void requestPause() {
        pauseRequested = true;
    }

    @Override
    public void logpoint(String module, int line, String text) {
        session.publish(new DebugOutputEvent(session.id(), run.runId(), DebugOutputEvent.LOGPOINT, text));
    }

    void console(String line) {
        if (stopped) {
            session.publish(new DebugOutputEvent(session.id(), run.runId(), DebugOutputEvent.CONSOLE, line));
        }
    }

    @Override
    public ResumeCommand paused(PausedRun view) {
        if (session.isEnded()) {
            return ResumeCommand.RELEASE;
        }
        if (!session.tryHoldPause()) {
            pauseRequested = false;
            return ResumeCommand.CONTINUE;
        }
        pauseRequested = false;
        session.clearPauseRequest();
        metrics.notePause(view.reason().kind());
        stopped = true;
        pauseLock.lock();
        try {
            paused = view;
        } finally {
            pauseLock.unlock();
        }
        try {
            session.publish(stoppedEvent(view));
            return pump(view);
        } finally {
            pauseLock.lock();
            try {
                paused = null;
                abandonQueued();
            } finally {
                pauseLock.unlock();
            }
            session.releasePause();
        }
    }

    boolean submit(DebugCommand command) {
        pauseLock.lock();
        try {
            if (paused == null) {
                return false;
            }
            commands.add(command);
            return true;
        } finally {
            pauseLock.unlock();
        }
    }

    void ended() {
        if (stopped) {
            final var outcome = run.isCancelled()
                    ? ScriptRunRecord.OUTCOME_CANCELLED
                    : run.failed() ? ScriptRunRecord.OUTCOME_ERROR : ScriptRunRecord.OUTCOME_OK;
            session.publish(new DebugEndedEvent(session.id(), run.runId(), outcome));
        }
        session.forget(this);
    }

    void release() {
        run.debugPort().detach(this);
    }

    private ResumeCommand pump(PausedRun view) {
        final var deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxPauseMs);
        try {
            while (true) {
                if (run.isCancelled()) {
                    return ResumeCommand.CONTINUE;
                }
                if (session.isEnded()) {
                    return ResumeCommand.RELEASE;
                }
                if (System.nanoTime() >= deadline) {
                    session.publish(new DebugReleasedEvent(session.id(), run.runId(), DebugReleasedEvent.PAUSE_LIMIT));
                    session.forget(this);
                    return ResumeCommand.RELEASE;
                }
                final var command = commands.poll(Globals.DEBUG_COMMAND_POLL_MS, TimeUnit.MILLISECONDS);
                final var resume = command == null ? null : command.runOn(view);
                if (resume != null) {
                    afterResume(resume);
                    return resume;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ResumeCommand.RELEASE;
        }
    }

    private void afterResume(ResumeCommand resume) {
        if (resume == ResumeCommand.RELEASE) {
            session.publish(new DebugReleasedEvent(session.id(), run.runId(), DebugReleasedEvent.DETACHED));
            session.forget(this);
            return;
        }
        session.publish(new DebugEventResponse(session.id(), DebugEventResponse.CONTINUED, run.runId()));
    }

    private void abandonQueued() {
        DebugCommand leftover;
        while ((leftover = commands.poll()) != null) {
            leftover.abandon();
        }
    }

    private OperationResponse stoppedEvent(PausedRun view) {
        final var top = view.topFrame();
        final var reason = view.reason();
        final var where = new DebugStoppedEvent.Where(node, run.kind().name(), run.procedure(), top.module(),
                top.line(), top.column());
        final var holdsLocks = run.holdsLocks();
        if (reason.kind() == StopKind.EXCEPTION) {
            return new DebugExceptionStoppedEvent(session.id(), run.runId(), where, holdsLocks, reason.errorName(),
                    reason.errorMessage());
        }
        if (reason.conditionError() != null) {
            return new DebugConditionStoppedEvent(session.id(), run.runId(), where, reason.breakpointIds(), holdsLocks,
                    reason.conditionError());
        }
        return new DebugStoppedEvent(session.id(), run.runId(), where, reason.kind().name().toLowerCase(Locale.ROOT),
                reason.breakpointIds(), holdsLocks);
    }
}
