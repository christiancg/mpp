package org.ccg.mpp.client;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.fs.io.LocalTrees;
import org.ccg.mpp.utils.FilePathGrammar;

public final class Upload {
    private final Connection connection;
    private final ClientOptions.Transfer transfer;
    private final PrintStream err;

    public Upload(Connection connection, ClientOptions.Transfer transfer, PrintStream err) {
        this.connection = connection;
        this.transfer = transfer;
        this.err = err;
    }

    public int run() {
        final var local = localRoot();
        final var remote = remoteRoot();
        final var tree = walk(local);
        for (final var relative : tree.folders()) {
            requireRemotePath(remote, relative);
        }
        for (final var relative : tree.files()) {
            requireRemotePath(remote, relative);
        }
        connection.sendOk(FileRequests.makeDirectory(transfer.project(), remote));
        for (final var relative : tree.folders()) {
            connection.sendOk(FileRequests.makeDirectory(transfer.project(), childOf(remote, relative)));
        }
        var bytes = 0L;
        for (final var relative : tree.files()) {
            bytes += writeFile(connection, transfer.project(), LocalTrees.resolve(local, relative),
                    childOf(remote, relative));
        }
        final var deleted = transfer.deleteExtra() ? deleteExtra(remote, tree) : 0L;
        err.println("uploaded " + tree.files().size() + " files (" + bytes + " bytes) to " + transfer.project() + ":"
                + remote + (transfer.deleteExtra() ? ", deleted " + deleted : ""));
        return ClientException.OK;
    }

    private Path localRoot() {
        try {
            final var local = Path.of(transfer.source());
            if (!LocalTrees.isFolder(local)) {
                throw failure("--upload needs a local directory, and '" + transfer.source() + "' is not one");
            }
            return local;
        } catch (InvalidPathException e) {
            throw failure("--upload needs a local directory, and '" + transfer.source() + "' is not a path");
        }
    }

    private String remoteRoot() {
        try {
            return FilePathGrammar.normalized(transfer.target());
        } catch (IllegalArgumentException e) {
            throw failure("--to '" + transfer.target() + "' is not a valid file path: " + e.getMessage());
        }
    }

    private LocalTrees.Tree walk(Path local) {
        try {
            return LocalTrees.walk(local);
        } catch (IOException | RuntimeException e) {
            throw failure("cannot read the directory '" + local + "': " + e.getMessage());
        }
    }

    private static void requireRemotePath(String remote, String relative) {
        try {
            FilePathGrammar.segmentsOf(childOf(remote, relative));
        } catch (IllegalArgumentException e) {
            throw failure("nothing was uploaded: '" + relative + "' cannot be a project file: " + e.getMessage());
        }
    }

    static String childOf(String folder, String relative) {
        return (folder.endsWith(FilePathGrammar.SEPARATOR) ? folder : folder + FilePathGrammar.SEPARATOR) + relative;
    }

    static long writeFile(Connection connection, String project, Path file, String path) {
        final var write = new StagedWrite(project, path, connection::sendOk);
        try (var content = LocalTrees.open(file)) {
            return write.copy(content);
        } catch (IOException e) {
            abandonQuietly(write);
            throw failure("cannot read '" + file + "': " + e.getMessage());
        } catch (ClientException e) {
            abandonQuietly(write);
            throw e;
        }
    }

    private static void abandonQuietly(StagedWrite write) {
        try {
            write.abandon();
        } catch (IOException | ClientException ignored) {
        }
    }

    private long deleteExtra(String remote, LocalTrees.Tree tree) {
        final var local = new HashSet<>(tree.folders());
        local.addAll(tree.files());
        final var entries = RemoteFiles.list(connection, transfer.project(), remote).orElse(List.of());
        final var removed = new ArrayList<String>();
        var deleted = 0L;
        for (final var entry : entries) {
            final var relative = RemoteFiles.relativeTo(remote, entry.path());
            if (local.contains(relative) || removed.stream().anyMatch(gone -> relative.startsWith(gone + "/"))) {
                continue;
            }
            final var reply = connection.sendOk(FileRequests.deleteFile(transfer.project(), entry.path()));
            deleted += countOf(reply.get(FileRequests.DELETED_COUNT));
            removed.add(relative);
        }
        return deleted;
    }

    private static long countOf(Object value) {
        return value instanceof JsonNumber number ? number.getValue().longValue() : 0L;
    }

    private static ClientException failure(String message) {
        return new ClientException(message, ClientException.FAILED);
    }
}
