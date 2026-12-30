package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.debug.BreakpointsSet;
import io.github.christiancg.mpp.client.debug.DebugContinuedEvent;
import io.github.christiancg.mpp.client.debug.DebugEndedEvent;
import io.github.christiancg.mpp.client.debug.DebugEvaluation;
import io.github.christiancg.mpp.client.debug.DebugEvent;
import io.github.christiancg.mpp.client.debug.DebugOutputEvent;
import io.github.christiancg.mpp.client.debug.DebugReleasedEvent;
import io.github.christiancg.mpp.client.debug.DebugScope;
import io.github.christiancg.mpp.client.debug.DebugSource;
import io.github.christiancg.mpp.client.debug.DebugStoppedEvent;
import io.github.christiancg.mpp.client.debug.DebugUnknownEvent;
import io.github.christiancg.mpp.client.debug.DebugVariable;
import io.github.christiancg.mpp.client.debug.PlacedBreakpoint;
import io.github.christiancg.mpp.client.debug.ScriptBreakpointsSet;
import io.github.christiancg.mpp.client.debug.StackFrame;
import io.github.christiancg.mpp.client.debug.StackTrace;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

final class DebugReplies {
    private static final String NAME = "name";
    private static final String LINE = "line";
    private static final String MODULE = "module";
    private static final String SOURCE_HASH = "sourceHash";
    private static final String REFERENCE = "variablesReference";
    private static final String INDEXED = "indexedVariables";
    private static final String REASON = "reason";

    private DebugReplies() {
    }

    static String sessionId(ObjectNode reply) {
        return text(reply, "sessionId");
    }

    static List<String> nodeIds(ObjectNode reply) {
        return ResponseDecoder.strings(reply.get("nodeIds"));
    }

    static BreakpointsSet breakpoints(ObjectNode reply) {
        return new BreakpointsSet(text(reply, "procedureName"), reply.path("version").asLong(-1),
                optional(reply, SOURCE_HASH), placed(reply), nodeIds(reply));
    }

    static ScriptBreakpointsSet scriptBreakpoints(ObjectNode reply) {
        return new ScriptBreakpointsSet(text(reply, "sourceHash"), placed(reply), nodeIds(reply));
    }

    private static List<PlacedBreakpoint> placed(ObjectNode reply) {
        return list(reply.get("breakpoints"), entry -> new PlacedBreakpoint(entry.path("id").asInt(0),
                entry.path(LINE).asInt(0), entry.path("verified").asBoolean(false), optional(entry, "message")));
    }

    static StackTrace stackTrace(ObjectNode reply) {
        final var frames = list(reply.get("frames"),
                frame -> new StackFrame(frame.path("id").asInt(0), text(frame, NAME), text(frame, MODULE),
                        frame.path(LINE).asInt(0), frame.path("column").asInt(0), optional(frame, SOURCE_HASH)));
        return new StackTrace(frames, reply.path("totalFrames").asInt(frames.size()));
    }

    static List<DebugScope> scopes(ObjectNode reply) {
        return list(reply.get("scopes"), scope -> new DebugScope(text(scope, NAME), scope.path(REFERENCE).asLong(0),
                scope.path("expensive").asBoolean(false)));
    }

    static List<DebugVariable> variables(ObjectNode reply) {
        return list(reply.get("variables"),
                variable -> new DebugVariable(text(variable, NAME), text(variable, "value"), text(variable, "type"),
                        variable.path(REFERENCE).asLong(0), variable.path("namedVariables").asInt(0),
                        variable.path(INDEXED).asInt(0)));
    }

    static DebugEvaluation evaluation(ObjectNode reply) {
        return new DebugEvaluation(text(reply, "value"), text(reply, "valueType"), reply.path(REFERENCE).asLong(0),
                reply.path(INDEXED).asInt(0));
    }

    static DebugSource source(ObjectNode reply) {
        return new DebugSource(text(reply, MODULE), text(reply, "source"), optional(reply, SOURCE_HASH));
    }

    static DebugEvent event(ObjectNode frame) {
        final var sessionId = sessionId(frame);
        final var runId = text(frame, "runId");
        final var event = text(frame, "event");
        return switch (event) {
            case "stopped" -> stopped(frame, sessionId, runId);
            case "continued" -> new DebugContinuedEvent(sessionId, runId);
            case "output" -> new DebugOutputEvent(sessionId, runId, text(frame, "category"), text(frame, "text"));
            case "ended" -> new DebugEndedEvent(sessionId, runId, text(frame, "outcome"));
            case "released" -> new DebugReleasedEvent(sessionId, runId, text(frame, REASON));
            default -> new DebugUnknownEvent(sessionId, runId, event, Documents.wrap(frame.deepCopy()));
        };
    }

    private static DebugStoppedEvent stopped(ObjectNode frame, String sessionId, String runId) {
        return new DebugStoppedEvent(sessionId, runId, text(frame, "nodeId"), text(frame, "kind"),
                text(frame, "procedureName"), text(frame, REASON), list(frame.get("breakpointIds"), id -> id.asInt(0)),
                text(frame, MODULE), frame.path(LINE).asInt(0), frame.path("column").asInt(0),
                frame.path("holdsLocks").asBoolean(false), optional(frame, "errorName"),
                optional(frame, "errorMessage"), optional(frame, "conditionError"));
    }

    private static <T> List<T> list(JsonNode array, Function<JsonNode, T> decode) {
        final var items = new ArrayList<T>();
        if (array != null && array.isArray()) {
            array.values().forEach(item -> items.add(decode.apply(item)));
        }
        return items;
    }

    private static String text(JsonNode node, String field) {
        return Optional.ofNullable(ResponseDecoder.textOrNull(node.get(field))).orElse("");
    }

    private static Optional<String> optional(JsonNode node, String field) {
        return Optional.ofNullable(ResponseDecoder.textOrNull(node.get(field)));
    }
}
