package org.ccg.mpp.simplejs.internal;

import static org.ccg.mpp.simplejs.host.ScriptErrorNames.TIMED_OUT_MESSAGE;

import org.ccg.mpp.simplejs.exceptions.ScriptCancelledException;
import org.ccg.mpp.simplejs.exceptions.ScriptLimitException;
import org.ccg.mpp.simplejs.exceptions.ScriptMemoryException;
import org.ccg.mpp.simplejs.exceptions.ScriptTimeoutException;
import org.ccg.mpp.simplejs.host.CancellationToken;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptHeapGuard;
import org.ccg.mpp.simplejs.internal.debug.Stepper;
import org.ccg.mpp.simplejs.nodes.Program;
import org.ccg.mpp.simplejs.values.JsValue;

final class RunLifecycle {
    private final Interpreter interpreter;
    private final CancellationToken cancellation;
    private final long memoryBudgetBytes;
    private long instructionsRemaining;
    private long instructionsUsed;
    private long peakBytesUsed;
    private long bytesRemaining;
    private long deadlineNanos;
    private boolean serving;

    RunLifecycle(Interpreter interpreter, ResourceLimits limits, CancellationToken cancellation) {
        this.interpreter = interpreter;
        this.cancellation = cancellation;
        this.memoryBudgetBytes = limits.memoryBudgetBytes();
        this.instructionsRemaining = limits.instructionBudget();
        this.bytesRemaining = limits.memoryBudgetBytes();
        this.deadlineNanos = limits.wallClockMillis() > 0
                ? System.nanoTime() + limits.wallClockMillis() * 1_000_000L
                : -1;
    }

    private static final long DEADLINE_CHECK_MASK = 0x3F;
    private static final long HEAP_CHECK_MASK = 0x3FFF;
    private static final long LARGE_CHARGE_BYTES = 65_536L;

    void tick() {
        if (instructionsRemaining >= 0) {
            if (instructionsRemaining == 0) {
                throw new ScriptLimitException("Script exceeded its instruction budget");
            }
            instructionsRemaining--;
        }
        instructionsUsed++;
        if (cancellation != null && cancellation.isCancelled()) {
            throw new ScriptCancelledException("Script was cancelled");
        }
        if ((instructionsUsed & DEADLINE_CHECK_MASK) == 0) {
            checkDeadline();
            pollDebugAttach();
            if ((instructionsUsed & HEAP_CHECK_MASK) == 0) {
                ScriptHeapGuard.check(0L);
            }
        }
    }

    void tick(long weight) {
        if (instructionsRemaining >= 0) {
            if (instructionsRemaining < weight) {
                instructionsRemaining = 0;
                throw new ScriptLimitException("Script exceeded its instruction budget");
            }
            instructionsRemaining -= weight;
        }
        instructionsUsed += weight;
        if (cancellation != null && cancellation.isCancelled()) {
            throw new ScriptCancelledException("Script was cancelled");
        }
        checkDeadline();
    }

    private void pollDebugAttach() {
        if (interpreter.getStepper() == null && interpreter.getDebugTarget() != null) {
            interpreter.setStepper(Stepper.attach(interpreter, interpreter.getDebugTarget()));
        }
    }

    void checkDeadline() {
        if (deadlineNanos >= 0 && System.nanoTime() >= deadlineNanos) {
            throw new ScriptTimeoutException(TIMED_OUT_MESSAGE);
        }
    }

    void charge(long bytes) {
        if (bytes >= LARGE_CHARGE_BYTES) {
            ScriptHeapGuard.check(bytes);
        }
        if (bytesRemaining < 0 || bytes <= 0) {
            return;
        }
        if (bytes > bytesRemaining) {
            throw new ScriptMemoryException("Script exceeded its memory budget");
        }
        bytesRemaining -= bytes;
        peakBytesUsed = Math.max(peakBytesUsed, memoryBudgetBytes - bytesRemaining);
    }

    void noteAllocation(long bytes) {
        if (bytes >= LARGE_CHARGE_BYTES) {
            ScriptHeapGuard.check(bytes);
        }
    }

    void release(long bytes) {
        if (bytesRemaining < 0 || bytes <= 0) {
            return;
        }
        bytesRemaining = Math.min(memoryBudgetBytes, bytesRemaining + bytes);
    }

    JsValue evalProgram(Program program) {
        return interpreter.runModule(program, (outcome, ignored) -> outcome).lastValue();
    }

    private static void cancelQuietly(Coroutine pending) {
        try {
            pending.cancel();
        } catch (RuntimeException ignored) {
        }
    }

    void cancelPendingCoroutines() {
        var next = 0;
        while (next < interpreter.getCoroutines().size()) {
            final var pending = interpreter.getCoroutines().get(next++);
            if (!pending.isDone()) {
                cancelQuietly(pending);
            }
        }
    }

    void beginTurn(long instructions, long memoryBytes, long turnDeadlineNanos) {
        serving = true;
        instructionsRemaining = instructions;
        bytesRemaining = memoryBytes;
        deadlineNanos = turnDeadlineNanos;
    }

    void extendDeadline(long nanos) {
        if (deadlineNanos >= 0) {
            deadlineNanos += nanos;
        }
    }

    CancellationToken getCancellation() {
        return cancellation;
    }

    long getMemoryBudgetBytes() {
        return memoryBudgetBytes;
    }

    long getDeadlineNanos() {
        return serving ? -1 : deadlineNanos;
    }

    long getPeakBytesUsed() {
        return peakBytesUsed;
    }

    long getInstructionsRemaining() {
        return instructionsRemaining;
    }

    void setInstructionsRemaining(long instructionsRemaining) {
        this.instructionsRemaining = instructionsRemaining;
    }

    long getInstructionsUsed() {
        return instructionsUsed;
    }

    void setInstructionsUsed(long instructionsUsed) {
        this.instructionsUsed = instructionsUsed;
    }

}
