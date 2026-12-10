package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.debug.Breakpoint;
import io.github.christiancg.mpp.client.debug.DebugAction;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.VariablesFilter;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.util.List;
import tools.jackson.databind.node.ObjectNode;

final class DebugRequests {
    private static final String SESSION_ID = "sessionId";
    private static final String RUN_ID = "runId";
    private static final String FRAME_ID = "frameId";
    private static final String ACTION = "action";

    private DebugRequests() {
    }

    static ObjectNode attach(String project, DebugOptions options) {
        return withOptions(RequestEncoder.of(Operation.DEBUG_ATTACH, project), options);
    }

    static ObjectNode configure(String sessionId, DebugOptions options) {
        return withOptions(session(Operation.DEBUG_CONFIGURE, sessionId), options);
    }

    static ObjectNode setBreakpoints(String sessionId, String procedureName, List<Breakpoint> breakpoints) {
        return withBreakpoints(session(Operation.DEBUG_SET_BREAKPOINTS, sessionId).put("procedureName", procedureName),
                breakpoints);
    }

    static ObjectNode setScriptBreakpoints(String sessionId, String script, List<Breakpoint> breakpoints) {
        return withBreakpoints(session(Operation.DEBUG_SET_BREAKPOINTS, sessionId).put("script", script), breakpoints);
    }

    private static ObjectNode withBreakpoints(ObjectNode request, List<Breakpoint> breakpoints) {
        final var array = request.putArray("breakpoints");
        for (final var breakpoint : breakpoints) {
            final var entry = array.addObject().put("line", breakpoint.line());
            breakpoint.condition().ifPresent(condition -> entry.put("condition", condition));
            breakpoint.hitCondition().ifPresent(hitCondition -> entry.put("hitCondition", hitCondition));
            breakpoint.logMessage().ifPresent(logMessage -> entry.put("logMessage", logMessage));
        }
        return request;
    }

    static ObjectNode control(String sessionId, String runId, DebugAction action) {
        return run(Operation.DEBUG_CONTROL, sessionId, runId).put(ACTION, action.name());
    }

    static ObjectNode pause(String sessionId) {
        return session(Operation.DEBUG_CONTROL, sessionId).put(ACTION, DebugAction.PAUSE.name());
    }

    static ObjectNode stackTrace(String sessionId, String runId, int startFrame, int levels) {
        return run(Operation.DEBUG_STACK_TRACE, sessionId, runId).put("startFrame", startFrame).put("levels", levels);
    }

    static ObjectNode scopes(String sessionId, String runId, int frameId) {
        return run(Operation.DEBUG_SCOPES, sessionId, runId).put(FRAME_ID, frameId);
    }

    static ObjectNode variables(String sessionId, String runId, long variablesReference) {
        return run(Operation.DEBUG_VARIABLES, sessionId, runId).put("variablesReference", variablesReference);
    }

    static ObjectNode variables(String sessionId, String runId, long variablesReference, VariablesFilter filter,
            int start, int count) {
        return variables(sessionId, runId, variablesReference).put("filter", filter.wireName()).put("start", start)
                .put("count", count);
    }

    static ObjectNode evaluate(String sessionId, String runId, int frameId, String expression) {
        return run(Operation.DEBUG_EVALUATE, sessionId, runId).put(FRAME_ID, frameId).put("expression", expression);
    }

    static ObjectNode source(String sessionId, String runId, String module) {
        return run(Operation.DEBUG_SOURCE, sessionId, runId).put("module", module);
    }

    static ObjectNode detach(String sessionId) {
        return session(Operation.DEBUG_DETACH, sessionId);
    }

    private static ObjectNode session(Operation operation, String sessionId) {
        return RequestEncoder.of(operation).put(SESSION_ID, sessionId);
    }

    private static ObjectNode run(Operation operation, String sessionId, String runId) {
        return session(operation, sessionId).put(RUN_ID, runId);
    }

    private static ObjectNode withOptions(ObjectNode request, DebugOptions options) {
        if (!options.kinds().isEmpty()) {
            final var kinds = request.putArray("kinds");
            options.kinds().forEach(kind -> kinds.add(kind.name()));
        }
        options.pauseOnThrow().ifPresent(pause -> request.put("pauseOnThrow", pause));
        return request;
    }
}
