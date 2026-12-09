package org.ccg.mpp.ops.debug;

import java.util.HashMap;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.DebugEvaluateRequest;
import org.ccg.mpp.ops.req.DebugScopesRequest;
import org.ccg.mpp.ops.req.DebugSourceRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.req.DebugVariablesRequest;
import org.ccg.mpp.ops.resp.DebugEvaluateResponse;
import org.ccg.mpp.ops.resp.DebugFrame;
import org.ccg.mpp.ops.resp.DebugScope;
import org.ccg.mpp.ops.resp.DebugScopesResponse;
import org.ccg.mpp.ops.resp.DebugSourceResponse;
import org.ccg.mpp.ops.resp.DebugStackTraceResponse;
import org.ccg.mpp.ops.resp.DebugVariable;
import org.ccg.mpp.ops.resp.DebugVariablesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.ModuleReferences;
import org.ccg.mpp.simplejs.debug.PausedRun;
import org.ccg.mpp.utils.JsonUtils;

final class DebugViews {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);

    private DebugViews() {
    }

    static OperationResponse stackTrace(PausedRun view, String project, DebugStackTraceRequest request) {
        final var hashes = new HashMap<String, String>();
        final var frames = view.stackTrace(request.getStartFrame(), request.getLevels()).stream()
                .map(frame -> new DebugFrame(frame.id(), frame.name(), frame.module(), frame.line(), frame.column(),
                        hashes.computeIfAbsent(frame.module(), module -> hashOf(sourceOf(view, project, module)))))
                .toList();
        return new DebugStackTraceResponse(frames, view.totalFrames());
    }

    static OperationResponse scopes(PausedRun view, DebugScopesRequest request) {
        return new DebugScopesResponse(view.scopes(request.getFrameId()).stream()
                .map(scope -> new DebugScope(scope.name(), scope.variablesReference(), scope.expensive())).toList());
    }

    static OperationResponse variables(PausedRun view, DebugVariablesRequest request) {
        return new DebugVariablesResponse(view
                .variables(request.getVariablesReference(), request.getFilter(), request.getStart(), request.getCount())
                .stream()
                .map(variable -> new DebugVariable(variable.name(), variable.value(), variable.type(),
                        variable.variablesReference(), variable.namedVariables(), variable.indexedVariables()))
                .toList());
    }

    static OperationResponse evaluate(PausedRun view, DebugEvaluateRequest request) {
        final var result = view.evaluate(request.getFrameId(), request.getExpression());
        return new DebugEvaluateResponse(result.value(), result.type(), result.variablesReference(),
                result.indexedVariables());
    }

    static OperationResponse source(PausedRun view, String project, DebugSourceRequest request) {
        final var source = sourceOf(view, project, request.getModule());
        if (source == null) {
            return new OperationResponse(OperationType.DEBUG_SOURCE, "No source for module " + request.getModule(),
                    ErrorCode.PROCEDURE_NOT_FOUND);
        }
        return new DebugSourceResponse(request.getModule(), source, JsonUtils.sha256(source));
    }

    private static String sourceOf(PausedRun view, String project, String module) {
        final var recorded = view.source(module);
        if (recorded != null) {
            return recorded;
        }
        final var sharedName = ModuleReferences.sharedModuleNameOf(module);
        if (sharedName != null) {
            final var shared = sharedModules.get(sharedName);
            return shared == null || !shared.isSharedWith(project) ? null : shared.getSource();
        }
        final var name = ModuleReferences.procedureNameOf(module);
        final var definition = name == null ? null : cache.getProcedure(project, name);
        return definition == null ? null : definition.getSource();
    }

    private static String hashOf(String source) {
        return source == null ? null : JsonUtils.sha256(source);
    }
}
