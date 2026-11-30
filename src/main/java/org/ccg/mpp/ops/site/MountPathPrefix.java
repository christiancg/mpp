package org.ccg.mpp.ops.site;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.config.Globals;

public final class MountPathPrefix {
    public static final String ROOT = "/";
    private static final String SEPARATOR = "/";
    private static final String FORBIDDEN_CHARACTERS = "%?#{}\\";
    private static final char FIRST_PRINTABLE = '!';
    private static final char LAST_PRINTABLE = '~';

    private MountPathPrefix() {
    }

    public static String normalized(String raw) {
        if (raw == null || !raw.startsWith(SEPARATOR)) {
            throw new IllegalArgumentException("pathPrefix must start with /");
        }
        if (raw.length() > Globals.ENTRYPOINT_MAX_PATH_CHARS) {
            throw new IllegalArgumentException(
                    "pathPrefix is longer than " + Globals.ENTRYPOINT_MAX_PATH_CHARS + " characters");
        }
        final var segments = segmentsOf(raw);
        return segments.isEmpty() ? ROOT : SEPARATOR + String.join(SEPARATOR, segments);
    }

    public static List<String> segmentsOf(String prefix) {
        final var trimmed = prefix.endsWith(SEPARATOR) ? prefix.substring(0, prefix.length() - 1) : prefix;
        final var segments = new ArrayList<String>();
        if (trimmed.isEmpty()) {
            return segments;
        }
        for (final var segment : trimmed.substring(1).split(SEPARATOR, -1)) {
            requireLiteral(segment);
            segments.add(segment);
        }
        if (segments.size() > Globals.ENTRYPOINT_MAX_SEGMENTS) {
            throw new IllegalArgumentException(
                    "pathPrefix has more than " + Globals.ENTRYPOINT_MAX_SEGMENTS + " segments");
        }
        return List.copyOf(segments);
    }

    private static void requireLiteral(String segment) {
        if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
            throw new IllegalArgumentException("pathPrefix holds an empty, '.' or '..' segment");
        }
        for (var i = 0; i < segment.length(); i++) {
            final var c = segment.charAt(i);
            if (c < FIRST_PRINTABLE || c > LAST_PRINTABLE || FORBIDDEN_CHARACTERS.indexOf(c) >= 0) {
                throw new IllegalArgumentException(
                        "pathPrefix segments are literal printable ASCII without spaces or " + FORBIDDEN_CHARACTERS);
            }
        }
    }
}
