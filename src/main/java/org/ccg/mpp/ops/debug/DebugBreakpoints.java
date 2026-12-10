package org.ccg.mpp.ops.debug;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.DebugBreakpointSpec;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.resp.DebugPlacedBreakpoint;
import org.ccg.mpp.ops.resp.DebugScriptBreakpointsResponse;
import org.ccg.mpp.ops.resp.DebugSetBreakpointsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.ModuleReferences;
import org.ccg.mpp.simplejs.debug.BreakpointSpec;
import org.ccg.mpp.simplejs.debug.BreakpointTable;
import org.ccg.mpp.simplejs.debug.HitCondition;
import org.ccg.mpp.simplejs.debug.StatementLines;
import org.ccg.mpp.utils.JsonUtils;

final class DebugBreakpoints {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final Configuration configuration = Configuration.getInstance();

    private DebugBreakpoints() {
    }

    static OperationResponse place(DebugSession session, DebugSetBreakpointsRequest request, DebugSessions sessions) {
        return request.getScript() == null
                ? placeInProcedure(session, request, sessions)
                : placeInScript(session, request, sessions);
    }

    private static OperationResponse placeInProcedure(DebugSession session, DebugSetBreakpointsRequest request,
            DebugSessions sessions) {
        final var name = request.getProcedureName();
        final var definition = cache.getProcedure(session.project(), name);
        final var lines = definition == null ? null : linesOf(definition.getSource());
        final var specs = new ArrayList<BreakpointSpec>();
        final var placed = placements(session, request, lines, specs,
                line -> refusalOf(definition == null, lines == null, line, name));
        session.setBreakpoints(ModuleReferences.PROCEDURE_SPECIFIER_PREFIX + name, specs);
        return new DebugSetBreakpointsResponse(name, definition == null ? -1 : definition.getVersion(),
                definition == null ? null : definition.getSourceHash(), placed, sessions.share(session));
    }

    private static OperationResponse placeInScript(DebugSession session, DebugSetBreakpointsRequest request,
            DebugSessions sessions) {
        final var script = request.getScript();
        if (script.getBytes(StandardCharsets.UTF_8).length > configuration.getScriptMaxSourceBytes()) {
            return new OperationResponse(OperationType.DEBUG_SET_BREAKPOINTS, ErrorCode.SCRIPT_TOO_LARGE);
        }
        final var hash = JsonUtils.sha256(script);
        StatementLines lines = null;
        String syntaxError = null;
        try {
            lines = StatementLines.of(script);
        } catch (RuntimeException e) {
            syntaxError = "The script does not parse: " + e.getMessage();
        }
        final var unparsed = syntaxError;
        final var specs = new ArrayList<BreakpointSpec>();
        final var placed = placements(session, request, lines, specs,
                line -> unparsed != null ? unparsed : "No statement at or after line " + line);
        if (!session.setScriptBreakpoints(BreakpointTable.scriptModule(hash), specs,
                Globals.DEBUG_MAX_SCRIPT_SOURCES)) {
            return new OperationResponse(OperationType.DEBUG_SET_BREAKPOINTS,
                    "a session holds breakpoints in at most " + Globals.DEBUG_MAX_SCRIPT_SOURCES + " scripts",
                    ErrorCode.VALIDATION_ERROR);
        }
        return new DebugScriptBreakpointsResponse(hash, placed, sessions.share(session));
    }

    private static List<DebugPlacedBreakpoint> placements(DebugSession session, DebugSetBreakpointsRequest request,
            StatementLines lines, List<BreakpointSpec> specs, IntFunction<String> refusal) {
        final var placed = new ArrayList<DebugPlacedBreakpoint>();
        for (final var requested : request.getBreakpoints()) {
            final var id = session.nextBreakpointId();
            final var line = lines == null ? -1 : lines.snap(requested.getLine());
            if (line < 1) {
                placed.add(
                        new DebugPlacedBreakpoint(id, requested.getLine(), false, refusal.apply(requested.getLine())));
                continue;
            }
            specs.add(specOf(id, line, requested));
            placed.add(new DebugPlacedBreakpoint(id, line, true, null));
        }
        return placed;
    }

    private static StatementLines linesOf(String source) {
        try {
            return StatementLines.of(source);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String refusalOf(boolean missing, boolean unparsed, int line, String name) {
        if (missing) {
            return "No procedure named '" + name + "'";
        }
        return unparsed ? "The procedure does not parse" : "No statement at or after line " + line;
    }

    private static BreakpointSpec specOf(int id, int line, DebugBreakpointSpec requested) {
        return new BreakpointSpec(id, line, blankToNull(requested.getCondition()),
                HitCondition.parse(requested.getHitCondition()), blankToNull(requested.getLogMessage()));
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
