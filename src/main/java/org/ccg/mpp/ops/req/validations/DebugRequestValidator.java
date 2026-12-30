package org.ccg.mpp.ops.req.validations;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.req.DebugAttachRequest;
import org.ccg.mpp.ops.req.DebugBreakpointSpec;
import org.ccg.mpp.ops.req.DebugConfigureRequest;
import org.ccg.mpp.ops.req.DebugControlRequest;
import org.ccg.mpp.ops.req.DebugEvaluateRequest;
import org.ccg.mpp.ops.req.DebugRunRequest;
import org.ccg.mpp.ops.req.DebugScopesRequest;
import org.ccg.mpp.ops.req.DebugSessionRequest;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.req.DebugSourceRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.req.DebugVariablesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.simplejs.debug.DebugLimits;
import org.ccg.mpp.simplejs.debug.HitCondition;
import org.ccg.mpp.simplejs.debug.ResumeCommand;

public final class DebugRequestValidator {
    private static final Set<String> FILTERS = Set.of("indexed", "named");

    private DebugRequestValidator() {
    }

    static ValidationResult validate(OperationRequest request) {
        return switch (request) {
            case DebugAttachRequest attach -> firstFailure(
                    NameValidations.validateProjectNameOnly(attach.getProjectName()), kinds(attach.getKinds()));
            case DebugConfigureRequest configure -> firstFailure(session(configure), kinds(configure.getKinds()));
            case DebugSetBreakpointsRequest breakpoints -> firstFailure(session(breakpoints), breakpoints(breakpoints));
            case DebugControlRequest control -> control(control);
            case DebugStackTraceRequest trace -> firstFailure(run(trace),
                    atLeastZero("startFrame", trace.getStartFrame()), atLeastZero("levels", trace.getLevels()));
            case DebugScopesRequest scopes -> firstFailure(run(scopes), atLeastZero("frameId", scopes.getFrameId()));
            case DebugVariablesRequest variables -> firstFailure(run(variables), variables(variables));
            case DebugEvaluateRequest evaluate ->
                firstFailure(run(evaluate), atLeastZero("frameId", evaluate.getFrameId()),
                        expression("expression", evaluate.getExpression(), true));
            case DebugSourceRequest source -> firstFailure(run(source), moduleRequired(source.getModule()));
            case DebugSessionRequest detach -> session(detach);
            default -> ValidationResult.fail("not a debug request");
        };
    }

    private static ValidationResult firstFailure(ValidationResult... results) {
        for (final var result : results) {
            if (!result.isValid()) {
                return result;
            }
        }
        return ValidationResult.ok();
    }

    private static ValidationResult session(DebugSessionRequest request) {
        return uuid("sessionId", request.getSessionId());
    }

    private static ValidationResult run(DebugRunRequest request) {
        return firstFailure(session(request), uuid("runId", request.getRunId()));
    }

    private static ValidationResult uuid(String field, String value) {
        if (value == null || value.isBlank()) {
            return ValidationResult.fail(field + " is required");
        }
        try {
            UUID.fromString(value);
            return ValidationResult.ok();
        } catch (IllegalArgumentException e) {
            return ValidationResult.fail(field + " must be a UUID");
        }
    }

    private static ValidationResult moduleRequired(String module) {
        return module == null || module.isBlank() ? ValidationResult.fail("module is required") : ValidationResult.ok();
    }

    private static ValidationResult atLeastZero(String field, int value) {
        return value < 0 ? ValidationResult.fail(field + " must be 0 or more") : ValidationResult.ok();
    }

    private static ValidationResult kinds(List<String> kinds) {
        if (kinds == null) {
            return ValidationResult.ok();
        }
        for (final var kind : kinds) {
            if (!isRunKind(kind)) {
                return ValidationResult
                        .fail("kinds must name script run kinds a session can pause, not '" + kind + "'");
            }
        }
        return ValidationResult.ok();
    }

    private static boolean isRunKind(String kind) {
        return kind != null && Arrays.stream(ScriptRunKind.values()).filter(known -> known != ScriptRunKind.SERVICE)
                .anyMatch(known -> known.name().equals(kind));
    }

    private static boolean isResumeCommand(String action) {
        return action != null && Arrays.stream(ResumeCommand.values()).anyMatch(known -> known.name().equals(action));
    }

    private static ValidationResult expression(String field, String text, boolean mandatory) {
        if (text == null) {
            return mandatory ? ValidationResult.fail(field + " is required") : ValidationResult.ok();
        }
        if (text.length() > DebugLimits.MAX_EXPRESSION_CHARS) {
            return ValidationResult.fail(field + " is at most " + DebugLimits.MAX_EXPRESSION_CHARS + " characters");
        }
        return mandatory && text.isBlank() ? ValidationResult.fail(field + " is required") : ValidationResult.ok();
    }

    private static ValidationResult breakpointTarget(DebugSetBreakpointsRequest request) {
        final var script = request.getScript();
        if ((request.getProcedureName() == null) == (script == null)) {
            return ValidationResult.fail("exactly one of procedureName and script is required");
        }
        if (script != null) {
            return script.isBlank() ? ValidationResult.fail("script must not be blank") : ValidationResult.ok();
        }
        return NameValidations.isValidProcedureName(request.getProcedureName())
                ? ValidationResult.ok()
                : ValidationResult.fail("procedureName must be a valid procedure name");
    }

    private static ValidationResult breakpoints(DebugSetBreakpointsRequest request) {
        final var target = breakpointTarget(request);
        if (!target.isValid()) {
            return target;
        }
        final var breakpoints = request.getBreakpoints();
        if (breakpoints == null) {
            return ValidationResult.fail("breakpoints is required");
        }
        if (breakpoints.size() > Globals.DEBUG_MAX_BREAKPOINTS) {
            return ValidationResult
                    .fail("a procedure or script holds at most " + Globals.DEBUG_MAX_BREAKPOINTS + " breakpoints");
        }
        for (final var breakpoint : breakpoints) {
            final var result = breakpoint(breakpoint);
            if (!result.isValid()) {
                return result;
            }
        }
        return ValidationResult.ok();
    }

    private static ValidationResult breakpoint(DebugBreakpointSpec breakpoint) {
        if (breakpoint == null || breakpoint.getLine() < 1) {
            return ValidationResult.fail("every breakpoint needs a line of 1 or more");
        }
        try {
            HitCondition.parse(breakpoint.getHitCondition());
        } catch (IllegalArgumentException e) {
            return ValidationResult.fail(e.getMessage());
        }
        return firstFailure(expression("condition", breakpoint.getCondition(), false),
                expression("logMessage", breakpoint.getLogMessage(), false));
    }

    private static ValidationResult control(DebugControlRequest request) {
        final var action = request.getAction();
        if (DebugControlRequest.PAUSE.equals(action)) {
            return request.getRunId() == null ? session(request) : run(request);
        }
        if (!isResumeCommand(action)) {
            return ValidationResult.fail("action must be CONTINUE, STEP_OVER, STEP_INTO, STEP_OUT, PAUSE or RELEASE");
        }
        return run(request);
    }

    private static ValidationResult variables(DebugVariablesRequest request) {
        if (request.getVariablesReference() < 1) {
            return ValidationResult.fail("variablesReference must be 1 or more");
        }
        if (request.getFilter() != null && !FILTERS.contains(request.getFilter())) {
            return ValidationResult.fail("filter must be 'indexed' or 'named'");
        }
        return firstFailure(atLeastZero("start", request.getStart()), atLeastZero("count", request.getCount()));
    }
}
