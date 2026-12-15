package org.ccg.mpp.ops;

import java.util.Map;
import java.util.function.Supplier;
import org.ccg.mpp.data.RequestTarget;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.middleware.MiddlewareChain;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.site.SiteResolver;

final class ServedTargetServing {
    private static final MiddlewareChains chains = IocContainer.get(MiddlewareChains.class);

    private ServedTargetServing() {
    }

    static HttpResponse serve(HttpRequest request, SiteResolver.Site site, RequestTarget target, String definer,
            Supplier<HttpResponse> server) {
        final var chain = chains.chainFor(site.projectName(), target);
        if (!chain.isUnreadable() && chain.ingress().isEmpty() && chain.egress().isEmpty()) {
            return server.get();
        }
        return MiddlewareAdmission.admitAndRun(request, site,
                new MiddlewareAdmission.Admitting(definer == null ? firstDefinerOf(chain) : definer,
                        MiddlewareAdmission.defaultTimeoutMillis(), chain, target,
                        new MiddlewareChainRunner.ChainTarget.Served(server), Map.of()));
    }

    private static String firstDefinerOf(MiddlewareChain chain) {
        if (!chain.ingress().isEmpty()) {
            return chain.ingress().getFirst().getDefiner();
        }
        return chain.egress().isEmpty() ? null : chain.egress().getFirst().getDefiner();
    }
}
