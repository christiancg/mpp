package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.debug.Breakpoint;
import io.github.christiancg.mpp.client.debug.BreakpointsSet;
import io.github.christiancg.mpp.client.debug.DebugAction;
import io.github.christiancg.mpp.client.debug.DebugEvaluation;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.DebugScope;
import io.github.christiancg.mpp.client.debug.DebugSession;
import io.github.christiancg.mpp.client.debug.DebugSource;
import io.github.christiancg.mpp.client.debug.DebugVariable;
import io.github.christiancg.mpp.client.debug.ScriptBreakpointsSet;
import io.github.christiancg.mpp.client.debug.StackTrace;
import io.github.christiancg.mpp.client.debug.VariablesFilter;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import tools.jackson.databind.node.ObjectNode;

public final class DebugChannelSession implements DebugSession {
    private final RequestChannel channel;
    private final String id;
    private final List<String> nodeIds;
    private final BooleanSupplier open;
    private final Runnable onDetach;
    private final AtomicBoolean detached = new AtomicBoolean();

    private DebugChannelSession(RequestChannel channel, ObjectNode reply, BooleanSupplier open, Runnable onDetach) {
        this.channel = channel;
        this.id = DebugReplies.sessionId(reply);
        this.nodeIds = List.copyOf(DebugReplies.nodeIds(reply));
        this.open = open;
        this.onDetach = onDetach;
    }

    public static DebugChannelSession attach(RequestChannel channel, String project, DebugOptions options,
            BooleanSupplier open, Runnable onDetach) {
        final var reply = channel.send(Operation.DEBUG_ATTACH,
                DebugRequests.attach(project, Objects.requireNonNull(options, "options")));
        return new DebugChannelSession(channel, reply, open, onDetach);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public List<String> nodeIds() {
        return nodeIds;
    }

    @Override
    public boolean isActive() {
        return !detached.get() && open.getAsBoolean();
    }

    @Override
    public List<String> configure(DebugOptions options) {
        return DebugReplies.nodeIds(channel.send(Operation.DEBUG_CONFIGURE,
                DebugRequests.configure(id, Objects.requireNonNull(options, "options"))));
    }

    @Override
    public BreakpointsSet setBreakpoints(String procedureName, List<Breakpoint> breakpoints) {
        return DebugReplies.breakpoints(channel.send(Operation.DEBUG_SET_BREAKPOINTS, DebugRequests.setBreakpoints(id,
                Objects.requireNonNull(procedureName, "procedureName"), List.copyOf(breakpoints))));
    }

    @Override
    public BreakpointsSet clearBreakpoints(String procedureName) {
        return setBreakpoints(procedureName, List.of());
    }

    @Override
    public ScriptBreakpointsSet setScriptBreakpoints(String script, List<Breakpoint> breakpoints) {
        return DebugReplies.scriptBreakpoints(channel.send(Operation.DEBUG_SET_BREAKPOINTS, DebugRequests
                .setScriptBreakpoints(id, Objects.requireNonNull(script, "script"), List.copyOf(breakpoints))));
    }

    @Override
    public void control(String runId, DebugAction action) {
        channel.send(Operation.DEBUG_CONTROL,
                DebugRequests.control(id, required(runId), Objects.requireNonNull(action, "action")));
    }

    @Override
    public void pause() {
        channel.send(Operation.DEBUG_CONTROL, DebugRequests.pause(id));
    }

    @Override
    public StackTrace stackTrace(String runId) {
        return stackTrace(runId, 0, 0);
    }

    @Override
    public StackTrace stackTrace(String runId, int startFrame, int levels) {
        return DebugReplies.stackTrace(channel.send(Operation.DEBUG_STACK_TRACE,
                DebugRequests.stackTrace(id, required(runId), startFrame, levels)));
    }

    @Override
    public List<DebugScope> scopes(String runId, int frameId) {
        return DebugReplies
                .scopes(channel.send(Operation.DEBUG_SCOPES, DebugRequests.scopes(id, required(runId), frameId)));
    }

    @Override
    public List<DebugVariable> variables(String runId, long variablesReference) {
        return DebugReplies.variables(channel.send(Operation.DEBUG_VARIABLES,
                DebugRequests.variables(id, required(runId), variablesReference)));
    }

    @Override
    public List<DebugVariable> variables(String runId, long variablesReference, VariablesFilter filter, int start,
            int count) {
        return DebugReplies.variables(channel.send(Operation.DEBUG_VARIABLES, DebugRequests.variables(id,
                required(runId), variablesReference, Objects.requireNonNull(filter, "filter"), start, count)));
    }

    @Override
    public DebugEvaluation evaluate(String runId, int frameId, String expression) {
        return DebugReplies.evaluation(channel.send(Operation.DEBUG_EVALUATE, DebugRequests.evaluate(id,
                required(runId), frameId, Objects.requireNonNull(expression, "expression"))));
    }

    @Override
    public DebugSource source(String runId, String module) {
        return DebugReplies.source(channel.send(Operation.DEBUG_SOURCE,
                DebugRequests.source(id, required(runId), Objects.requireNonNull(module, "module"))));
    }

    @Override
    public void detach() {
        if (!detached.compareAndSet(false, true)) {
            return;
        }
        try {
            if (open.getAsBoolean()) {
                channel.send(Operation.DEBUG_DETACH, DebugRequests.detach(id));
            }
        } finally {
            onDetach.run();
        }
    }

    @Override
    public void close() {
        detach();
    }

    private static String required(String runId) {
        return Objects.requireNonNull(runId, "runId");
    }
}
