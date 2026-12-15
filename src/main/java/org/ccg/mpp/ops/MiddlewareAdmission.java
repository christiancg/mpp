package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.MiddlewareTarget;
import org.ccg.mpp.data.RequestTarget;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.entrypoint.EntrypointArgs;
import org.ccg.mpp.ops.entrypoint.MalformedBodyException;
import org.ccg.mpp.ops.entrypoint.ReplyEnvelope;
import org.ccg.mpp.ops.middleware.MiddlewareChain;
import org.ccg.mpp.ops.site.SiteResolver;

final class MiddlewareAdmission {
    private static final ScriptAdmission admission = IocContainer.get(ScriptAdmission.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final Logger logger = Logger.logFor(MiddlewareAdmission.class);

    record Admitting(String definer, long timeoutMillis, MiddlewareChain chain, RequestTarget target,
            MiddlewareChainRunner.ChainTarget chainTarget, Map<String, String> pathParams) {
    }

    private MiddlewareAdmission() {
    }

    static HttpResponse admitAndRun(HttpRequest request, SiteResolver.Site site, Admitting admitting) {
        if (!configuration.isScriptsEnabled()) {
            return HttpResponse.error(503, "Scripts are disabled on this server");
        }
        final var chain = admitting.chain();
        if (chain.isUnreadable()) {
            logger.warning("A request for " + describe(admitting.target()) + " in project '" + site.projectName()
                    + "' arrived, but the project's middlewares are unreadable: " + chain.unreadableReason());
            return ReplyEnvelope.failure(null).toHttpResponse();
        }
        return switch (admission.acquire(admitting.definer(), site.projectName(), false)) {
            case ScriptAdmission.Refusal limited ->
                HttpResponse.error(503, "Too many scripts are running (" + limited.scope() + " limit), retry shortly")
                        .withHeader("Retry-After", String.valueOf(Globals.HTTP_RETRY_AFTER_SECONDS));
            case ScriptAdmission.Permit permit -> {
                try (permit) {
                    yield runAdmitted(request, site, admitting);
                }
            }
        };
    }

    static long defaultTimeoutMillis() {
        return Math.min(configuration.longValue(ConfigKey.ENTRYPOINT_TIMEOUT_MS),
                configuration.longValue(ConfigKey.ENTRYPOINT_MAX_TIMEOUT_MS));
    }

    private static HttpResponse runAdmitted(HttpRequest request, SiteResolver.Site site, Admitting admitting) {
        final byte[] body;
        try {
            body = request.body();
        } catch (IOException e) {
            return HttpResponse.error(408, "The request body did not arrive in time").closing();
        }
        final var target = admitting.target();
        final var entrypointName = target.kind() == MiddlewareTarget.ENTRYPOINT ? target.name() : null;
        final JsonObject args;
        try {
            args = EntrypointArgs.of(request, entrypointName, site.path(), admitting.pathParams(), body);
        } catch (MalformedBodyException e) {
            return HttpResponse.error(400, e.getMessage());
        }
        final var chainRequest = new MiddlewareChainRunner.ChainRequest(site.projectName(), target,
                request.head().method(), site.path(), admitting.pathParams().keySet(),
                new AtomicLong(System.currentTimeMillis() + admitting.timeoutMillis()), admitting.chainTarget());
        return MiddlewareChainRunner.run(chainRequest, args, admitting.chain()).toHttpResponse();
    }

    private static String describe(RequestTarget target) {
        return target.kind() + (target.name() == null ? "" : " '" + target.name() + "'");
    }
}
