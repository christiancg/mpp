package org.ccg.mpp.client.mcp;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.fs.io.LocalTrees;

public final class LocalRoot {
    private final Path root;
    private final String refusal;

    private LocalRoot(Path root, String refusal) {
        this.root = root;
        this.refusal = refusal;
    }

    public static LocalRoot of(String configured) {
        return of(configured, Path.of("").toAbsolutePath());
    }

    public static LocalRoot of(String configured, Path workingDirectory) {
        final Path requested;
        try {
            requested = (configured == null ? workingDirectory : workingDirectory.resolve(configured)).normalize();
        } catch (InvalidPathException e) {
            return refused("--local-root '" + configured + "' is not a path");
        }
        if (configured == null && requested.getParent() == null) {
            return refused("the working directory " + requested + " is a filesystem root, so local files are off;"
                    + " restart the MCP server with --local-root <directory>");
        }
        if (!LocalTrees.isFolder(requested)) {
            return refused("the local root " + requested + " is not a directory; restart the MCP server with"
                    + " --local-root <directory>");
        }
        try {
            return new LocalRoot(LocalTrees.realPathOfNearestExisting(requested), null);
        } catch (IOException e) {
            return refused("cannot resolve the local root " + requested + ": " + e.getMessage());
        }
    }

    private static LocalRoot refused(String refusal) {
        return new LocalRoot(null, refusal);
    }

    public String describe() {
        return refusal == null ? root.toString() : refusal;
    }

    public Path resolve(String requested) {
        if (refusal != null) {
            throw failure(refusal);
        }
        final Path candidate;
        try {
            candidate = root.resolve(requested).normalize();
        } catch (InvalidPathException e) {
            throw failure("'" + requested + "' is not a local path");
        }
        return requireInside(candidate, requested);
    }

    public Path requireInside(Path path, String shownAs) {
        final Path real;
        try {
            real = LocalTrees.realPathOfNearestExisting(path);
        } catch (IOException e) {
            throw failure("cannot resolve '" + shownAs + "': " + e.getMessage());
        }
        if (!real.startsWith(root)) {
            throw failure("'" + shownAs + "' is outside the local root " + root
                    + "; restart the MCP server with a wider --local-root");
        }
        return real;
    }

    private static ClientException failure(String message) {
        return new ClientException(message, ClientException.FAILED);
    }
}
