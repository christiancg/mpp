package org.ccg.mpp.ops.debug;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.req.DebugAttachRequest;
import org.ccg.mpp.ops.req.DebugConfigureRequest;
import org.ccg.mpp.ops.req.DebugControlRequest;
import org.ccg.mpp.ops.req.DebugDetachRequest;
import org.ccg.mpp.ops.req.DebugEvaluateRequest;
import org.ccg.mpp.ops.req.DebugRunRequest;
import org.ccg.mpp.ops.req.DebugScopesRequest;
import org.ccg.mpp.ops.req.DebugSessionRequest;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.req.DebugSourceRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.req.DebugVariablesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.resp.DebugAttachResponse;
import org.ccg.mpp.ops.resp.DebugCoverageResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.debug.PausedRun;
import org.ccg.mpp.simplejs.debug.ResumeCommand;

public final class DebugOperationHelper {
    private static final Configuration configuration = Configuration.getInstance();
    private static final DebugSessions sessions = IocContainer.get(DebugSessions.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final EJson eJson = IocContainer.get(EJson.class);

    private DebugOperationHelper() {
    }

    public static OperationResponse process(OperationRequest request, UUID clientId, String actingUser) {
        final var type = request.getType();
        final var refusal = refusal(type);
        if (refusal != null) {
            return refusal;
        }
        return OperationResponse.respondOrError(type, ErrorCode.ERROR_PROCESSING_DEBUG_OPERATION, () -> {
            if (request instanceof DebugAttachRequest attach) {
                return attach(attach, clientId, actingUser);
            }
            final var session = sessions.ownedBy(((DebugSessionRequest) request).getSessionId(), clientId);
            if (session == null) {
                return new OperationResponse(type, ErrorCode.DEBUG_SESSION_NOT_FOUND);
            }
            if (DebugAuthority.lacksManage(actingUser, session.project())) {
                return new OperationResponse(type, ErrorCode.NO_PERMISSIONS);
            }
            return onSession(request, session, actingUser);
        });
    }

    public static OperationResponse processForPeer(OperationRequest request, String actingUser) {
        final var type = request.getType();
        final var refusal = refusal(type);
        if (refusal != null) {
            return refusal;
        }
        if (!(request instanceof DebugRunRequest runRequest)) {
            return new OperationResponse(type, ErrorCode.INVALID_REQUEST);
        }
        final var session = sessions.mirror(runRequest.getSessionId());
        if (session == null || !session.username().equals(actingUser)) {
            return new OperationResponse(type, ErrorCode.DEBUG_SESSION_NOT_FOUND);
        }
        if (isSessionWidePause(request)) {
            session.requestPause();
            return OperationResponse.ok(type, "Pause requested");
        }
        return OperationResponse.respondOrError(type, ErrorCode.ERROR_PROCESSING_DEBUG_OPERATION,
                () -> onRun(runRequest, session));
    }

    public static String forwardIfRemote(OperationRequest request, String rawJson, UUID clientId, String actingUser) {
        if (!(request instanceof DebugRunRequest runRequest) || isSessionWidePause(request) || rawJson == null) {
            return null;
        }
        final var session = sessions.ownedBy(runRequest.getSessionId(), clientId);
        if (session == null || session.controller(runRequest.getRunId()) != null
                || DebugAuthority.lacksManage(actingUser, session.project())) {
            return null;
        }
        final var address = session.remoteAddress(runRequest.getRunId());
        if (address == null) {
            return null;
        }
        final var answer = sessions.relay().forward(address, rawJson, actingUser);
        return answer != null
                ? answer
                : eJson.toJson(new OperationResponse(request.getType(), ErrorCode.DEBUG_RUN_NOT_PAUSED));
    }

    private static OperationResponse refusal(OperationType type) {
        if (!configuration.isScriptsEnabled()) {
            return new OperationResponse(type, ErrorCode.SCRIPTS_DISABLED);
        }
        if (!configuration.booleanValue(ConfigKey.SCRIPT_DEBUG_ENABLED)) {
            return new OperationResponse(type, ErrorCode.DEBUGGING_DISABLED);
        }
        return null;
    }

    private static boolean isSessionWidePause(OperationRequest request) {
        return request instanceof DebugControlRequest control && DebugControlRequest.PAUSE.equals(control.getAction())
                && control.getRunId() == null;
    }

    private static OperationResponse attach(DebugAttachRequest request, UUID clientId, String actingUser) {
        final var project = request.getProjectName();
        if (cache.getAdminProjectEntry(project) == null) {
            return new OperationResponse(OperationType.DEBUG_ATTACH, ErrorCode.PROJECT_NOT_FOUND);
        }
        final var maxSessions = configuration.intValue(ConfigKey.MAX_DEBUG_SESSIONS);
        if (maxSessions > 0 && sessions.localSessionCount() >= maxSessions) {
            return new OperationResponse(OperationType.DEBUG_ATTACH, ErrorCode.TOO_MANY_DEBUG_SESSIONS);
        }
        final var session = sessions.attachLocal(clientId, actingUser, project, kindsOf(request.getKinds()),
                Boolean.TRUE.equals(request.getPauseOnThrow()));
        final var nodes = sessions.share(session);
        sessions.offerRunning(session);
        return new DebugAttachResponse(session.id(), nodes);
    }

    private static Set<ScriptRunKind> kindsOf(List<String> names) {
        final var kinds = EnumSet.noneOf(ScriptRunKind.class);
        if (names != null) {
            names.forEach(name -> kinds.add(ScriptRunKind.valueOf(name)));
        }
        return kinds;
    }

    private static OperationResponse onSession(OperationRequest request, DebugSession session, String actingUser)
            throws InterruptedException {
        return switch (request) {
            case DebugConfigureRequest configure -> {
                session.configure(configure.getKinds() == null ? null : kindsOf(configure.getKinds()),
                        configure.getPauseOnThrow());
                yield new DebugCoverageResponse(OperationType.DEBUG_CONFIGURE, "Debug session configured",
                        sessions.share(session));
            }
            case DebugSetBreakpointsRequest breakpoints -> DebugBreakpoints.place(session, breakpoints, sessions);
            case DebugDetachRequest ignored -> {
                sessions.end(session);
                yield OperationResponse.ok(OperationType.DEBUG_DETACH, "Debug session detached");
            }
            case DebugControlRequest pause when isSessionWidePause(pause) -> {
                session.requestPause();
                sessions.relay().broadcast(eJson.toJson(pause), actingUser);
                yield OperationResponse.ok(OperationType.DEBUG_CONTROL, "Pause requested");
            }
            case DebugRunRequest run -> onRun(run, session);
            default -> new OperationResponse(request.getType(), ErrorCode.INVALID_REQUEST);
        };
    }

    private static OperationResponse onRun(DebugRunRequest request, DebugSession session) throws InterruptedException {
        final var type = request.getType();
        final var controller = session.controller(request.getRunId());
        if (controller == null) {
            return new OperationResponse(type, ErrorCode.DEBUG_RUN_NOT_PAUSED);
        }
        if (request instanceof DebugControlRequest control && DebugControlRequest.PAUSE.equals(control.getAction())) {
            controller.requestPause();
            return OperationResponse.ok(type, "Pause requested");
        }
        final var command = commandFor(request, session.project());
        if (!controller.submit(command)) {
            return new OperationResponse(type, ErrorCode.DEBUG_RUN_NOT_PAUSED);
        }
        return command.await(configuration.longValue(ConfigKey.SCRIPT_DEBUG_MAX_PAUSE_MS));
    }

    private static DebugCommand commandFor(DebugRunRequest request, String project) {
        final var type = request.getType();
        return switch (request) {
            case DebugControlRequest control -> DebugCommand.resume(type, ResumeCommand.valueOf(control.getAction()));
            case DebugStackTraceRequest trace -> inspect(type, view -> DebugViews.stackTrace(view, project, trace));
            case DebugScopesRequest scopes -> inspect(type, view -> DebugViews.scopes(view, scopes));
            case DebugVariablesRequest variables -> inspect(type, view -> DebugViews.variables(view, variables));
            case DebugEvaluateRequest evaluate -> inspect(type, view -> DebugViews.evaluate(view, evaluate));
            case DebugSourceRequest source -> inspect(type, view -> DebugViews.source(view, project, source));
            default -> inspect(type, _ -> new OperationResponse(type, ErrorCode.INVALID_REQUEST));
        };
    }

    private static DebugCommand inspect(OperationType type, Function<PausedRun, OperationResponse> inspection) {
        return DebugCommand.inspect(type, inspection);
    }
}
