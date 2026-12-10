package org.ccg.mpp.ops.debug;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.cluster.msg.DebugBreakpointEntry;
import org.ccg.mpp.cluster.msg.DebugSessionDescriptor;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.req.validations.NameValidations;
import org.ccg.mpp.simplejs.debug.BreakpointSpec;
import org.ccg.mpp.simplejs.debug.BreakpointTable;
import org.ccg.mpp.simplejs.debug.DebugLimits;
import org.ccg.mpp.simplejs.debug.HitCondition;

final class DebugDescriptors {
    record Accepted(Set<ScriptRunKind> kinds, Map<String, List<BreakpointSpec>> breakpoints) {
    }

    private DebugDescriptors() {
    }

    static DebugSessionDescriptor of(DebugSession session, String origin, boolean detached) {
        final var entries = new ArrayList<DebugBreakpointEntry>();
        session.breakpointSpecs().forEach((module, specs) -> {
            for (final var spec : specs) {
                entries.add(new DebugBreakpointEntry(module, spec.id(), spec.line(), spec.condition(),
                        spec.hitCondition() == null ? null : spec.hitCondition().text(), spec.logMessage()));
            }
        });
        final var kinds = session.kinds().stream().map(Enum::name).sorted().toList();
        final var identity = session.identity();
        return new DebugSessionDescriptor(identity.id(), origin, identity.username(), identity.project(), kinds,
                session.pauseOnThrow(), entries, session.generation(), detached);
    }

    static Accepted validate(DebugSessionDescriptor descriptor) {
        if (descriptor == null || descriptor.getSessionId() == null || descriptor.getOrigin() == null
                || descriptor.getUsername() == null || !NameValidations.isName(descriptor.getProject())) {
            return null;
        }
        final var kinds = EnumSet.noneOf(ScriptRunKind.class);
        for (final var kind : descriptor.getKinds() == null ? List.<String>of() : descriptor.getKinds()) {
            final var known = Arrays.stream(ScriptRunKind.values()).filter(candidate -> candidate.name().equals(kind))
                    .findFirst();
            if (known.isEmpty()) {
                return null;
            }
            kinds.add(known.get());
        }
        final var entries = descriptor.getBreakpoints() == null
                ? List.<DebugBreakpointEntry>of()
                : descriptor.getBreakpoints();
        if (entries.size() > Globals.DEBUG_MAX_BREAKPOINTS) {
            return null;
        }
        final var breakpoints = new HashMap<String, List<BreakpointSpec>>();
        for (final var entry : entries) {
            final var spec = specOf(entry);
            if (spec == null) {
                return null;
            }
            breakpoints.computeIfAbsent(entry.getModule(), _ -> new ArrayList<>()).add(spec);
        }
        if (breakpoints.keySet().stream().filter(BreakpointTable::isScriptModule)
                .count() > Globals.DEBUG_MAX_SCRIPT_SOURCES) {
            return null;
        }
        return new Accepted(kinds, breakpoints);
    }

    private static BreakpointSpec specOf(DebugBreakpointEntry entry) {
        if (entry.getModule() == null || entry.getLine() < 1 || tooLong(entry.getCondition())
                || tooLong(entry.getLogMessage())) {
            return null;
        }
        try {
            return new BreakpointSpec(entry.getId(), entry.getLine(), entry.getCondition(),
                    HitCondition.parse(entry.getHitCondition()), entry.getLogMessage());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean tooLong(String expression) {
        return expression != null && expression.length() > DebugLimits.MAX_EXPRESSION_CHARS;
    }
}
