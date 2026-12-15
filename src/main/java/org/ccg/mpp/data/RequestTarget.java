package org.ccg.mpp.data;

import java.util.List;

public record RequestTarget(MiddlewareTarget kind, String name, String method, List<String> segments) {
    public RequestTarget {
        segments = List.copyOf(segments);
    }

    public static RequestTarget of(EntrypointDefinition entrypoint) {
        return new RequestTarget(MiddlewareTarget.ENTRYPOINT, entrypoint.getName(), entrypoint.getMethod(),
                RouteSegments.of(entrypoint.getPath()));
    }
}
