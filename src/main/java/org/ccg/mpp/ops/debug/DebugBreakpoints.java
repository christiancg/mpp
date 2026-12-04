package org.ccg.mpp.ops.debug;

import java.util.ArrayList;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.DebugBreakpointSpec;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.resp.DebugPlacedBreakpoint;
import org.ccg.mpp.ops.resp.DebugSetBreakpointsResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.ModuleReferences;
import org.ccg.mpp.simplejs.debug.BreakpointSpec;
import org.ccg.mpp.simplejs.debug.HitCondition;
import org.ccg.mpp.simplejs.debug.StatementLines;

final class DebugBreakpoints {
    private static final Cache cache = IocContainer.get(Cache.class);

    private DebugBreakpoints() {
    }

    static OperationResponse place(DebugSession session, DebugSetBreakpointsRequest request, DebugSessions sessions) {
        final var name = request.getProcedureName();
        final var definition = cache.getProcedure(session.project(), name);
        final var lines = definition == null ? null : linesOf(definition.getSource());
        final var placed = new ArrayList<DebugPlacedBreakpoint>();
        final var specs = new ArrayList<BreakpointSpec>();
        for (final var requested : request.getBreakpoints()) {
            final var id = session.nextBreakpointId();
            final var line = lines == null ? -1 : lines.snap(requested.getLine());
            if (line < 1) {
                placed.add(new DebugPlacedBreakpoint(id, requested.getLine(), false,
                        refusalOf(definition == null, lines == null, requested.getLine(), name)));
                continue;
            }
            specs.add(specOf(id, line, requested));
            placed.add(new DebugPlacedBreakpoint(id, line, true, null));
        }
        session.setBreakpoints(ModuleReferences.PROCEDURE_SPECIFIER_PREFIX + name, specs);
        return new DebugSetBreakpointsResponse(name, definition == null ? -1 : definition.getVersion(),
                definition == null ? null : definition.getSourceHash(), placed, sessions.share(session));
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
