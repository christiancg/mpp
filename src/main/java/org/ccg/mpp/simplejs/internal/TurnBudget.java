package org.ccg.mpp.simplejs.internal;

import org.ccg.mpp.simplejs.host.ServiceLimits;
import org.ccg.mpp.simplejs.values.JsPromise;

final class TurnBudget implements EventLoop.Turns {
    private final Interpreter interpreter;
    private final ServiceLimits limits;
    private long carriedBytes;
    private long instructionsAtBegin;
    private boolean inTurn;

    TurnBudget(Interpreter interpreter, ServiceLimits limits) {
        this.interpreter = interpreter;
        this.limits = limits;
    }

    @Override
    public void begin() {
        limits.gate().beforeTurn();
        inTurn = true;
        instructionsAtBegin = interpreter.getLifecycle().getInstructionsUsed();
        final var memory = limits.turnMemoryBytes();
        final var timeout = limits.turnTimeoutMillis();
        interpreter.getLifecycle().beginTurn(limits.turnInstructionBudget(),
                memory < 0 ? -1 : Math.max(0, memory - carriedBytes),
                timeout < 0 ? -1 : System.nanoTime() + timeout * 1_000_000L);
    }

    @Override
    public void end() {
        if (!inTurn) {
            return;
        }
        inTurn = false;
        final var eventLoop = interpreter.getEventLoop();
        final var promises = eventLoop.promises();
        promises.removeIf(this::settled);
        final var coroutines = interpreter.getCoroutines();
        coroutines.removeIf(Coroutine::isDone);
        carriedBytes = promises.size() * JsPromise.PROMISE_BYTES + coroutines.size() * Interpreter.COROUTINE_BYTES
                + eventLoop.retainedBytes();
        limits.gate().afterTurn(interpreter.getLifecycle().getInstructionsUsed() - instructionsAtBegin);
        Thread.yield();
    }

    private boolean settled(JsPromise promise) {
        if (promise.getState() == JsPromise.State.PENDING) {
            return false;
        }
        if (promise.isUnhandledRejection() && interpreter.getHost().limits().reportUnhandledRejections()) {
            final var console = interpreter.getHost().console();
            if (console != null) {
                console.accept("UnhandledPromiseRejection: " + JsCoercion.describe(promise.getResult()));
            }
        }
        return true;
    }
}
