package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.EntrypointDefinition;
import org.ccg.mpp.data.ProcedureDefinition;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.entrypoint.EntrypointArgs;
import org.ccg.mpp.ops.entrypoint.MalformedBodyException;
import org.ccg.mpp.ops.entrypoint.ReplyEnvelope;
import org.ccg.mpp.ops.entrypoint.RouteMatch;
import org.ccg.mpp.ops.middleware.MiddlewareChain;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.site.SiteResolver;

public final class EntrypointServing {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final MiddlewareChains chains = IocContainer.get(MiddlewareChains.class);
    private static final ScriptAdmission admission = IocContainer.get(ScriptAdmission.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final Logger logger = Logger.logFor(EntrypointServing.class);
    static final String NO_ROUTE = "No entrypoint serves this path";

    private EntrypointServing() {
    }

    static HttpResponse serve(HttpRequest request, SiteResolver.Site target, RouteMatch.Found found) {
        final var definition = found.definition();
        final var projectName = target.projectName();
        if (!definition.isEnabled()) {
            return HttpResponse.error(404, NO_ROUTE);
        }
        final var procedure = cache.getProcedure(projectName, definition.getProcedureName());
        if (procedure == null || !procedure.isEnabled()) {
            logger.warning("Entrypoint '" + definition.getName() + "' in project '" + projectName
                    + "' was called, but its procedure '" + definition.getProcedureName() + "' is missing or disabled");
            return HttpResponse.error(500, "Internal Server Error");
        }
        final var refusal = DefinerAuthority.refusal(definition.getDefiner(), projectName, null);
        if (refusal != null) {
            DefinerAuthority.disableEntrypoint(projectName, definition, refusal);
            return HttpResponse.error(404, NO_ROUTE);
        }
        if (!configuration.isScriptsEnabled()) {
            return HttpResponse.error(503, "Scripts are disabled on this server");
        }
        final var chain = chains.chainFor(projectName, definition);
        if (chain.isUnreadable()) {
            logger.warning("Entrypoint '" + definition.getName() + "' in project '" + projectName
                    + "' was called, but the project's middlewares are unreadable: " + chain.unreadableReason());
            return ReplyEnvelope.failure(null).toHttpResponse();
        }
        return switch (admission.acquire(definition.getDefiner(), projectName, false)) {
            case ScriptAdmission.Refusal limited ->
                HttpResponse.error(503, "Too many scripts are running (" + limited.scope() + " limit), retry shortly")
                        .withHeader("Retry-After", String.valueOf(Globals.HTTP_RETRY_AFTER_SECONDS));
            case ScriptAdmission.Permit permit -> {
                try (permit) {
                    yield runAdmitted(request, target, found, new Admitted(procedure, chain));
                }
            }
        };
    }

    private record Admitted(ProcedureDefinition procedure, MiddlewareChain chain) {
    }

    private static HttpResponse runAdmitted(HttpRequest request, SiteResolver.Site target, RouteMatch.Found found,
            Admitted admitted) {
        final var definition = found.definition();
        final byte[] body;
        try {
            body = request.body();
        } catch (IOException e) {
            return HttpResponse.error(408, "The request body did not arrive in time").closing();
        }
        final JsonObject args;
        try {
            args = EntrypointArgs.of(request, definition.getName(), target.path(), found.pathParams(), body);
        } catch (MalformedBodyException e) {
            return HttpResponse.error(400, e.getMessage());
        }
        final var chainRequest = new MiddlewareChainRunner.ChainRequest(target.projectName(), definition,
                request.head().method(), target.path(), found.pathParams().keySet(),
                new AtomicLong(System.currentTimeMillis() + timeoutMillis(definition)));
        return MiddlewareChainRunner.run(chainRequest, args, admitted.chain(), admitted.procedure()).toHttpResponse();
    }

    static long timeoutMillis(EntrypointDefinition definition) {
        final var requested = definition.getTimeoutMs() > 0
                ? definition.getTimeoutMs()
                : configuration.longValue(ConfigKey.ENTRYPOINT_TIMEOUT_MS);
        return Math.min(requested, configuration.longValue(ConfigKey.ENTRYPOINT_MAX_TIMEOUT_MS));
    }
}
