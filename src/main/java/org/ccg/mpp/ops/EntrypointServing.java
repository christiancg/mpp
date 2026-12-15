package org.ccg.mpp.ops;

import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.EntrypointDefinition;
import org.ccg.mpp.data.RequestTarget;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.entrypoint.RouteMatch;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.site.SiteResolver;

public final class EntrypointServing {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final MiddlewareChains chains = IocContainer.get(MiddlewareChains.class);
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
        final var chain = chains.chainFor(projectName, definition);
        return MiddlewareAdmission.admitAndRun(request, target,
                new MiddlewareAdmission.Admitting(definition.getDefiner(), timeoutMillis(definition), chain,
                        RequestTarget.of(definition),
                        new MiddlewareChainRunner.ChainTarget.Procedure(definition, procedure), found.pathParams()));
    }

    static long timeoutMillis(EntrypointDefinition definition) {
        final var requested = definition.getTimeoutMs() > 0
                ? definition.getTimeoutMs()
                : configuration.longValue(ConfigKey.ENTRYPOINT_TIMEOUT_MS);
        return Math.min(requested, configuration.longValue(ConfigKey.ENTRYPOINT_MAX_TIMEOUT_MS));
    }
}
