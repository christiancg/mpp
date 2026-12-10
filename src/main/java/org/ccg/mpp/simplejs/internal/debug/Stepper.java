package org.ccg.mpp.simplejs.internal.debug;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.simplejs.debug.DebugController;
import org.ccg.mpp.simplejs.debug.DebugEvaluationException;
import org.ccg.mpp.simplejs.debug.DebugTarget;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.debug.StopKind;
import org.ccg.mpp.simplejs.debug.StopReason;
import org.ccg.mpp.simplejs.exceptions.ScriptCancelledException;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.interpreter.CallStack;
import org.ccg.mpp.simplejs.nodes.Statement;
import org.ccg.mpp.simplejs.values.JsValue;

public final class Stepper {
    private final Interpreter interpreter;
    private final DebugTarget target;
    private final DebugController controller;
    private final String breakpointModule;
    private final Map<Integer, Long> hits = new HashMap<>();
    private final Map<String, String> sources = new HashMap<>();
    private ResumeCommand mode = ResumeCommand.CONTINUE;
    private CallStack.Segment stepSegment;
    private int stepDepth;
    private int suspensions;
    private RuntimeException lastPausedError;

    private Stepper(Interpreter interpreter, DebugTarget target, DebugController controller) {
        this.interpreter = interpreter;
        this.target = target;
        this.controller = controller;
        this.breakpointModule = target.breakpointModule();
    }

    public static Stepper attach(Interpreter interpreter, DebugTarget target) {
        if (target == null) {
            return null;
        }
        final var controller = target.port().controller();
        return controller == null ? null : new Stepper(interpreter, target, controller);
    }

    public void recordSource(String module, String source) {
        if (module != null && source != null) {
            sources.put(module, source);
        }
    }

    public void enterFunction(Environment activation) {
        if (suspensions == 0) {
            interpreter.getCallStack().noteFrameEntered(activation);
        }
    }

    public void beforeStatement(Statement statement, Environment environment) {
        if (suspensions > 0 || detachedFromPort()) {
            return;
        }
        final var position = statement.getPosition();
        if (position == null) {
            return;
        }
        final var line = position.line();
        final var newLine = interpreter.getCallStack().noteStatement(environment, line);
        if (newLine && stepTargetReached()) {
            pause(StopReason.of(StopKind.STEP));
            return;
        }
        if (controller.pauseRequested()) {
            pause(StopReason.of(StopKind.PAUSE));
            return;
        }
        if (newLine) {
            checkBreakpoint(line, environment);
        }
    }

    public void onThrow(RuntimeException error) {
        if (suspensions > 0 || error == lastPausedError || !controller.pauseOnThrow() || detachedFromPort()) {
            return;
        }
        lastPausedError = error;
        final var description = ErrorDescription.of(error);
        pause(StopReason.exception(description.name(), description.message()));
    }

    public void debuggerStatement() {
        if (suspensions == 0 && !detachedFromPort()) {
            pause(StopReason.of(StopKind.DEBUGGER));
        }
    }

    String moduleName(String raw) {
        return CallStack.TOP_LEVEL_MODULE.equals(raw) && target.module() != null ? target.module() : raw;
    }

    String sourceOf(String module) {
        if (module != null && module.equals(moduleName(CallStack.TOP_LEVEL_MODULE)) && target.source() != null) {
            return target.source();
        }
        return sources.get(module);
    }

    JsValue evaluate(Environment environment, String expression) {
        suspensions++;
        try {
            return WatchEvaluator.evaluate(interpreter, environment, expression);
        } finally {
            suspensions--;
        }
    }

    private boolean detachedFromPort() {
        if (target.port().controller() == controller) {
            return false;
        }
        if (interpreter.getStepper() == this) {
            interpreter.setStepper(null);
        }
        return true;
    }

    private void checkBreakpoint(int line, Environment environment) {
        final var raw = interpreter.getCallStack().currentModule();
        final var key = CallStack.TOP_LEVEL_MODULE.equals(raw) && breakpointModule != null ? breakpointModule : raw;
        if (key == null) {
            return;
        }
        final var spec = controller.breakpoints().at(key, line);
        if (spec == null) {
            return;
        }
        String conditionError = null;
        if (spec.condition() != null) {
            try {
                if (!JsCoercion.toBoolean(evaluate(environment, spec.condition()))) {
                    return;
                }
            } catch (DebugEvaluationException failure) {
                conditionError = failure.errorName() + ": " + failure.getMessage();
            }
        }
        if (spec.hitCondition() != null && !spec.hitCondition().accepts(hits.merge(spec.id(), 1L, Long::sum))) {
            return;
        }
        if (spec.isLogpoint() && conditionError == null) {
            controller.logpoint(moduleName(raw), line,
                    LogMessage.render(spec.logMessage(), expression -> evaluate(environment, expression)));
            return;
        }
        pause(StopReason.breakpoint(spec.id(), conditionError));
    }

    private boolean stepTargetReached() {
        final var callStack = interpreter.getCallStack();
        return switch (mode) {
            case STEP_INTO -> true;
            case STEP_OVER ->
                stepSegment.isFinished() || callStack.currentSegment() == stepSegment && callStack.depth() <= stepDepth;
            case STEP_OUT ->
                stepSegment.isFinished() || callStack.currentSegment() == stepSegment && callStack.depth() < stepDepth;
            default -> false;
        };
    }

    private void pause(StopReason reason) {
        final var view = new PausedRunView(interpreter, this, reason);
        final var started = System.nanoTime();
        final ResumeCommand command;
        try {
            command = controller.paused(view);
        } finally {
            view.invalidate();
        }
        final var pausedNanos = System.nanoTime() - started;
        interpreter.extendDeadline(pausedNanos);
        target.port().addPausedMillis(TimeUnit.NANOSECONDS.toMillis(pausedNanos));
        if (interpreter.getCancellation() != null && interpreter.getCancellation().isCancelled()) {
            throw new ScriptCancelledException("Script was cancelled");
        }
        resume(command);
    }

    private void resume(ResumeCommand command) {
        mode = command == null ? ResumeCommand.CONTINUE : command;
        stepSegment = interpreter.getCallStack().currentSegment();
        stepDepth = interpreter.getCallStack().depth();
        if (mode == ResumeCommand.RELEASE) {
            target.port().detach(controller);
            interpreter.setStepper(null);
        }
    }
}
