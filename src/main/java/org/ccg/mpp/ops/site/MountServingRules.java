package org.ccg.mpp.ops.site;

import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.ProjectFilePath;
import org.ccg.mpp.ex.InvalidFilePathException;

public final class MountServingRules {
    private static final char FIRST_PRINTABLE = ' ';
    private static final char LAST_PRINTABLE = '~';

    private MountServingRules() {
    }

    public static String problemWith(String pathPrefix, String directory, String indexFile, String fallbackFile,
            String cacheControl) {
        try {
            MountPathPrefix.normalized(pathPrefix);
            ProjectFilePath.parse(directory);
            requireRelativeFile(indexFile, "indexFile");
            requireRelativeFile(fallbackFile, "fallbackFile");
        } catch (IllegalArgumentException | InvalidFilePathException e) {
            return e.getMessage();
        }
        return cacheControlProblem(cacheControl);
    }

    private static void requireRelativeFile(String file, String field) throws InvalidFilePathException {
        if (file == null || file.isEmpty()) {
            return;
        }
        if (ProjectFilePath.parse(file).isRoot()) {
            throw new IllegalArgumentException(field + " must name a file inside the directory");
        }
    }

    private static String cacheControlProblem(String cacheControl) {
        if (cacheControl == null) {
            return null;
        }
        if (cacheControl.isEmpty() || cacheControl.length() > Globals.STATIC_MOUNT_MAX_CACHE_CONTROL_CHARS) {
            return "cacheControl must hold 1 to " + Globals.STATIC_MOUNT_MAX_CACHE_CONTROL_CHARS + " characters";
        }
        for (var i = 0; i < cacheControl.length(); i++) {
            final var c = cacheControl.charAt(i);
            if (c < FIRST_PRINTABLE || c > LAST_PRINTABLE) {
                return "cacheControl must be printable ASCII";
            }
        }
        return null;
    }
}
