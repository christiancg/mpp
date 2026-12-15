package org.ccg.mpp.ops;

import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.MiddlewareTarget;
import org.ccg.mpp.data.RequestTarget;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.http.MalformedEncodingException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.entrypoint.EntrypointRouter;
import org.ccg.mpp.ops.entrypoint.RouteMatch;
import org.ccg.mpp.ops.site.MountTable;
import org.ccg.mpp.ops.site.SiteResolver;
import org.ccg.mpp.ops.site.StaticFileServer;

public final class HttpSiteDispatcher {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final EntrypointRouter router = IocContainer.get(EntrypointRouter.class);
    private static final MountTable mountTable = IocContainer.get(MountTable.class);
    private static final String GET = "GET";
    private static final String HEAD = "HEAD";
    private static final Set<String> MOUNT_METHODS = Set.of(GET, HEAD);
    private static final int ROUTE_ATTEMPTS = 2;

    private HttpSiteDispatcher() {
    }

    public static HttpResponse handle(HttpRequest request) {
        final SiteResolver.Site site;
        try {
            site = SiteResolver.resolve(request.head());
        } catch (MalformedEncodingException e) {
            return HttpResponse.error(400, "The path is not valid: " + e.getMessage());
        }
        if (site == null || cache.getAdminProjectEntry(site.projectName()) == null) {
            return noRoute();
        }
        for (var attempt = 0; attempt < ROUTE_ATTEMPTS; attempt++) {
            final var match = router.table(site.projectName()).match(request.head().method(), site.segments());
            if (!(match instanceof RouteMatch.Found found)) {
                return mountedOr(request, site, match);
            }
            final var current = cache.getEntrypoint(site.projectName(), found.definition().getName());
            if (current != null && current.getVersion() == found.definition().getVersion()) {
                return EntrypointServing.serve(request, site, found);
            }
            router.reload(site.projectName());
        }
        return noRoute();
    }

    private static HttpResponse mountedOr(HttpRequest request, SiteResolver.Site site, RouteMatch match) {
        final var method = request.head().method();
        if (!MOUNT_METHODS.contains(method) || HEAD.equals(method) && servesGet(match)) {
            return unroutedThroughMiddlewares(request, site, match);
        }
        final var mounted = mountTable.match(site.projectName(), site.segments());
        if (mounted == null) {
            return unroutedThroughMiddlewares(request, site, match);
        }
        final var mount = mounted.mount();
        final var target = new RequestTarget(MiddlewareTarget.FILE, mount.getName(), matchedMethod(method),
                site.segments());
        return ServedTargetServing.serve(request, site, target, mount.getDefiner(),
                () -> StaticFileServer.serve(request, site, mounted));
    }

    private static HttpResponse unroutedThroughMiddlewares(HttpRequest request, SiteResolver.Site site,
            RouteMatch match) {
        final var target = new RequestTarget(MiddlewareTarget.UNROUTED, null, matchedMethod(request.head().method()),
                site.segments());
        return ServedTargetServing.serve(request, site, target, null, () -> unrouted(match));
    }

    private static String matchedMethod(String method) {
        return HEAD.equals(method) ? GET : method;
    }

    private static boolean servesGet(RouteMatch match) {
        return match instanceof RouteMatch.MethodNotAllowed(var allowed) && allowed.contains(GET);
    }

    private static HttpResponse unrouted(RouteMatch match) {
        if (match instanceof RouteMatch.MethodNotAllowed(var allowed)) {
            return HttpResponse.error(405, "Method not allowed").withHeader("Allow", String.join(", ", allowed));
        }
        return noRoute();
    }

    private static HttpResponse noRoute() {
        return HttpResponse.error(404, EntrypointServing.NO_ROUTE);
    }
}
