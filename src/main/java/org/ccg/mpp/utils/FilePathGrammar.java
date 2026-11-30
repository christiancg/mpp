package org.ccg.mpp.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.ccg.mpp.config.Globals;

public final class FilePathGrammar {
    public static final String SEPARATOR = "/";
    private static final String CURRENT = ".";
    private static final String PARENT = "..";
    private static final String FORBIDDEN_CHARACTERS = "/\\:*?\"<>|%#";
    private static final char FIRST_PRINTABLE = ' ';
    private static final char LAST_PRINTABLE = '~';
    private static final int RAW_LENGTH_FACTOR = 4;
    private static final Set<String> DEVICE_NAMES = Set.of("con", "prn", "aux", "nul", "com1", "com2", "com3", "com4",
            "com5", "com6", "com7", "com8", "com9", "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8",
            "lpt9");

    private FilePathGrammar() {
    }

    public static List<String> segmentsOf(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("A file path is required");
        }
        if (raw.length() > Globals.FILE_PATH_MAX_CHARS * RAW_LENGTH_FACTOR) {
            throw new IllegalArgumentException(
                    "The path is longer than " + Globals.FILE_PATH_MAX_CHARS + " characters");
        }
        final var segments = new ArrayList<String>();
        for (final var segment : raw.split(SEPARATOR, -1)) {
            if (segment.isEmpty() || CURRENT.equals(segment)) {
                continue;
            }
            if (PARENT.equals(segment)) {
                if (segments.isEmpty()) {
                    throw new IllegalArgumentException("The path '" + raw + "' climbs above the project's root");
                }
                segments.removeLast();
                continue;
            }
            requireValidSegment(segment);
            segments.add(segment);
        }
        if (segments.size() > Globals.FILE_PATH_MAX_SEGMENTS) {
            throw new IllegalArgumentException(
                    "The path has more than " + Globals.FILE_PATH_MAX_SEGMENTS + " segments");
        }
        if (textOf(segments).length() > Globals.FILE_PATH_MAX_CHARS) {
            throw new IllegalArgumentException(
                    "The path is longer than " + Globals.FILE_PATH_MAX_CHARS + " characters");
        }
        return segments;
    }

    public static String textOf(List<String> segments) {
        return SEPARATOR + String.join(SEPARATOR, segments);
    }

    public static String normalized(String raw) {
        return textOf(segmentsOf(raw));
    }

    private static void requireValidSegment(String segment) {
        if (segment.length() > Globals.FILE_SEGMENT_MAX_CHARS) {
            throw new IllegalArgumentException(
                    "The name '" + segment + "' is longer than " + Globals.FILE_SEGMENT_MAX_CHARS + " characters");
        }
        for (var i = 0; i < segment.length(); i++) {
            final var c = segment.charAt(i);
            if (c < FIRST_PRINTABLE || c > LAST_PRINTABLE || FORBIDDEN_CHARACTERS.indexOf(c) >= 0) {
                throw new IllegalArgumentException("The name '" + segment
                        + "' holds a character a file name cannot have; names take printable ASCII except "
                        + FORBIDDEN_CHARACTERS);
            }
        }
        if (segment.startsWith(" ") || segment.endsWith(" ")) {
            throw new IllegalArgumentException("The name '" + segment + "' starts or ends with a space");
        }
        if (segment.endsWith(CURRENT)) {
            throw new IllegalArgumentException("The name '" + segment + "' ends with a dot");
        }
        final var dot = segment.indexOf('.');
        final var stem = (dot < 0 ? segment : segment.substring(0, dot)).toLowerCase(Locale.ROOT);
        if (DEVICE_NAMES.contains(stem)) {
            throw new IllegalArgumentException("The name '" + segment + "' is reserved by Windows");
        }
    }
}
