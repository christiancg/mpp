package org.ccg.mpp.utils;

import java.security.SecureRandom;
import java.util.HexFormat;
import org.ccg.mpp.config.Globals;

public final class StagingPaths {
    private static final String UPLOAD_MARKER = ".upload-";
    private static final String HIDDEN_PREFIX = ".";
    private static final int SUFFIX_BYTES = 4;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private StagingPaths() {
    }

    public static String uploadSiblingOf(String path) {
        final var slash = path.lastIndexOf(FilePathGrammar.SEPARATOR);
        final var folder = path.substring(0, slash + 1);
        final var name = path.substring(slash + 1);
        final var suffix = UPLOAD_MARKER + HEX.formatHex(randomBytes());
        final var room = Globals.FILE_SEGMENT_MAX_CHARS - suffix.length() - HIDDEN_PREFIX.length();
        return folder + HIDDEN_PREFIX + (name.length() > room ? name.substring(0, room) : name) + suffix;
    }

    private static byte[] randomBytes() {
        final var bytes = new byte[SUFFIX_BYTES];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
