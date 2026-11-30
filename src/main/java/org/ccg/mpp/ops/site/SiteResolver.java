package org.ccg.mpp.ops.site;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.HostProjects;
import org.ccg.mpp.http.HttpRequestHead;
import org.ccg.mpp.http.PercentDecoding;

public final class SiteResolver {
    private static final Configuration configuration = Configuration.getInstance();
    private static final String SEPARATOR = "/";
    private static volatile Mapping mapping = new Mapping("", Map.of());

    private record Mapping(String raw, Map<String, String> hosts) {
    }

    public record Site(String projectName, String path, List<String> segments, boolean trailingSlash) {
    }

    private SiteResolver() {
    }

    public static Site resolve(HttpRequestHead head) {
        final var rawPath = head.path();
        final var mapped = mappedProject(head.header("Host"));
        final var parts = new ArrayList<>(List.of(rawPath.substring(1).split(SEPARATOR, -1)));
        final String projectName;
        if (mapped != null) {
            projectName = mapped;
        } else {
            if (parts.getFirst().isEmpty()) {
                return null;
            }
            projectName = PercentDecoding.decode(parts.removeFirst(), false);
        }
        final var trailingSlash = !parts.isEmpty() && parts.getLast().isEmpty();
        if (trailingSlash) {
            parts.removeLast();
        }
        final var segments = new ArrayList<String>(parts.size());
        for (final var part : parts) {
            if (part.isEmpty()) {
                return null;
            }
            segments.add(PercentDecoding.decode(part, false));
        }
        return new Site(projectName, SEPARATOR + String.join(SEPARATOR, parts), List.copyOf(segments), trailingSlash);
    }

    private static String mappedProject(String hostHeader) {
        if (hostHeader == null || hostHeader.isBlank()) {
            return null;
        }
        final var raw = configuration.stringValue(ConfigKey.HTTP_HOST_PROJECTS);
        var current = mapping;
        if (!current.raw().equals(raw)) {
            current = new Mapping(raw, HostProjects.parse(raw));
            mapping = current;
        }
        return current.hosts().isEmpty() ? null : current.hosts().get(HostProjects.hostOf(hostHeader));
    }
}
