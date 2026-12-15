package org.ccg.mpp.data;

import java.util.List;

public final class RouteSegments {
    private static final String ROOT = "/";

    private RouteSegments() {
    }

    public static List<String> of(String path) {
        if (path == null || ROOT.equals(path)) {
            return List.of();
        }
        return List.of(path.substring(1).split(ROOT, -1));
    }
}
