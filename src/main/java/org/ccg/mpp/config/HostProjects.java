package org.ccg.mpp.config;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class HostProjects {
    private static final Pattern HOST = Pattern
            .compile("(?=.{1,253}$)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*");
    private static final Pattern PROJECT = Pattern.compile("[a-zA-Z0-9_-]{3,64}");
    private static final String PAIR_SEPARATOR = ",";
    private static final char ASSIGNMENT = '=';

    private HostProjects() {
    }

    public static Map<String, String> parse(String value) {
        final var mapped = new LinkedHashMap<String, String>();
        if (value == null || value.isBlank()) {
            return Map.of();
        }
        for (final var rawPair : value.split(PAIR_SEPARATOR, -1)) {
            final var pair = rawPair.trim();
            final var equals = pair.indexOf(ASSIGNMENT);
            if (equals <= 0) {
                throw new IllegalArgumentException("must be host=project pairs separated by commas, but held: " + pair);
            }
            final var host = hostOf(pair.substring(0, equals));
            final var project = pair.substring(equals + 1).trim();
            if (!HOST.matcher(host).matches()) {
                throw new IllegalArgumentException("must map host names, but held: " + host);
            }
            if (!PROJECT.matcher(project).matches()) {
                throw new IllegalArgumentException("must map to project names, but held: " + project);
            }
            if (mapped.put(host, project) != null) {
                throw new IllegalArgumentException("maps the host " + host + " twice");
            }
        }
        return Map.copyOf(mapped);
    }

    public static String hostOf(String hostHeader) {
        var host = hostHeader.trim().toLowerCase(Locale.ROOT);
        final var colon = host.lastIndexOf(':');
        if (colon > 0 && host.indexOf(']') < colon) {
            host = host.substring(0, colon);
        }
        return host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
    }
}
