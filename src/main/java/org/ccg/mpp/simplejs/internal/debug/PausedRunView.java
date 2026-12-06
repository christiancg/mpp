package org.ccg.mpp.simplejs.internal.debug;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.debug.PausedRun;
import org.ccg.mpp.simplejs.debug.ScopeView;
import org.ccg.mpp.simplejs.debug.StackFrameView;
import org.ccg.mpp.simplejs.debug.StalePauseException;
import org.ccg.mpp.simplejs.debug.StopReason;
import org.ccg.mpp.simplejs.debug.VariableView;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.EnvironmentInspection;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.interpreter.CallStack;

final class PausedRunView implements PausedRun {
    private static final String LOCAL = "Local";
    private static final String BLOCK = "Block";
    private static final String CLOSURE = "Closure";
    private static final String MODULE = "Module";

    private final Stepper stepper;
    private final StopReason reason;
    private final List<CallStack.FramePosition> frames;
    private final List<Environment> environments = new ArrayList<>();
    private final List<Object> handles = new ArrayList<>();
    private final VariableExpansion expansion = new VariableExpansion(this::register);
    private boolean valid = true;

    PausedRunView(Interpreter interpreter, Stepper stepper, StopReason reason) {
        this.stepper = stepper;
        this.reason = reason;
        this.frames = interpreter.getCallStack().framePositions();
        for (var i = 0; i < frames.size(); i++) {
            environments.add(interpreter.getCallStack().environmentOfFrame(i));
        }
    }

    void invalidate() {
        valid = false;
        handles.clear();
    }

    private void requireValid() {
        if (!valid) {
            throw new StalePauseException("The run is no longer paused");
        }
    }

    private int register(Object target) {
        handles.add(target);
        return handles.size();
    }

    @Override
    public StopReason reason() {
        return reason;
    }

    @Override
    public StackFrameView topFrame() {
        return stackTrace(0, 1).getFirst();
    }

    @Override
    public int totalFrames() {
        return frames.size();
    }

    @Override
    public List<StackFrameView> stackTrace(int startFrame, int levels) {
        requireValid();
        final var end = levels <= 0 ? frames.size() : (int) Math.min(frames.size(), (long) startFrame + levels);
        final var views = new ArrayList<StackFrameView>();
        for (var i = Math.max(0, startFrame); i < end; i++) {
            final var frame = frames.get(i);
            views.add(new StackFrameView(i, frame.function() == null ? CallStack.TOP_LEVEL_MODULE : frame.function(),
                    stepper.moduleName(frame.module()), frame.line(), frame.column()));
        }
        return views;
    }

    @Override
    public List<ScopeView> scopes(int frameId) {
        final var scopes = new ArrayList<ScopeView>();
        var current = frameEnvironment(frameId);
        var local = true;
        while (current != null) {
            final var root = EnvironmentInspection.isRoot(current);
            final var functionScope = EnvironmentInspection.isFunctionScope(current);
            final String name;
            if (root) {
                name = MODULE;
            } else if (local) {
                name = functionScope ? LOCAL : BLOCK;
            } else {
                name = CLOSURE;
            }
            final var thisValue = LOCAL.equals(name) ? EnvironmentInspection.thisOf(current) : null;
            if (LOCAL.equals(name) || !EnvironmentInspection.bindingsOf(current).isEmpty()) {
                scopes.add(new ScopeView(name, register(new VariableExpansion.ScopeHandle(current, thisValue)), false));
            }
            if (functionScope) {
                local = false;
            }
            current = EnvironmentInspection.parentOf(current);
        }
        return scopes;
    }

    @Override
    public List<VariableView> variables(int reference, String filter, int start, int count) {
        requireValid();
        if (reference <= 0 || reference > handles.size()) {
            throw new StalePauseException("No variables with reference " + reference + " in this pause");
        }
        return expansion.children(handles.get(reference - 1), filter, start, count);
    }

    @Override
    public VariableView evaluate(int frameId, String expression) {
        final var environment = frameEnvironment(frameId);
        return expansion.view("result", stepper.evaluate(environment, expression));
    }

    @Override
    public String source(String module) {
        requireValid();
        return stepper.sourceOf(module);
    }

    private Environment frameEnvironment(int frameId) {
        requireValid();
        if (frameId < 0 || frameId >= environments.size()) {
            throw new StalePauseException("No frame " + frameId + " in this pause");
        }
        return environments.get(frameId);
    }
}
