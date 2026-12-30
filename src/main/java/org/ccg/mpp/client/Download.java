package org.ccg.mpp.client;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.fs.io.LocalTrees;
import org.ccg.mpp.utils.FilePathGrammar;

public final class Download {
    private final Connection connection;
    private final ClientOptions.Transfer transfer;
    private final PrintStream err;

    public Download(Connection connection, ClientOptions.Transfer transfer, PrintStream err) {
        this.connection = connection;
        this.transfer = transfer;
        this.err = err;
    }

    public int run() {
        final var remote = remoteRoot();
        final var local = localRoot();
        final var entries = RemoteFiles.list(connection, transfer.project(), remote)
                .orElseThrow(() -> failure("there is no directory " + remote + " in project " + transfer.project()));
        final var files = new ArrayList<RemoteFiles.Entry>();
        for (final var entry : entries) {
            if (entry.folder()) {
                createFolders(LocalTrees.resolve(local, RemoteFiles.relativeTo(remote, entry.path())));
            } else {
                files.add(entry);
            }
        }
        refuseOverwrites(local, remote, files);
        var bytes = 0L;
        var downloaded = 0;
        for (final var entry : files) {
            final var written = download(entry.path(),
                    LocalTrees.resolve(local, RemoteFiles.relativeTo(remote, entry.path())));
            if (written >= 0) {
                bytes += written;
                downloaded++;
            }
        }
        err.println("downloaded " + downloaded + " files (" + bytes + " bytes) from " + transfer.project() + ":"
                + remote + " to " + local);
        return ClientException.OK;
    }

    public long downloadFile(String remotePath, Path localFile) {
        final String remote;
        try {
            remote = FilePathGrammar.normalized(remotePath);
        } catch (IllegalArgumentException e) {
            throw failure("'" + remotePath + "' is not a valid file path: " + e.getMessage());
        }
        if (!transfer.overwrite() && LocalTrees.exists(localFile)) {
            throw failure(
                    "nothing was downloaded: '" + localFile + "' already exists; allow overwriting to replace it");
        }
        final var written = download(remote, localFile);
        if (written < 0) {
            throw failure("there is no file " + remote + " in project " + transfer.project());
        }
        return written;
    }

    private String remoteRoot() {
        try {
            return FilePathGrammar.normalized(transfer.source());
        } catch (IllegalArgumentException e) {
            throw failure("--download '" + transfer.source() + "' is not a valid file path: " + e.getMessage());
        }
    }

    private Path localRoot() {
        try {
            return Path.of(transfer.target());
        } catch (InvalidPathException e) {
            throw failure("--to '" + transfer.target() + "' is not a local path");
        }
    }

    private static void createFolders(Path folder) {
        try {
            LocalTrees.createFolders(folder);
        } catch (IOException e) {
            throw failure("cannot create the directory '" + folder + "': " + e.getMessage());
        }
    }

    private void refuseOverwrites(Path local, String remote, List<RemoteFiles.Entry> files) {
        if (transfer.overwrite()) {
            return;
        }
        for (final var entry : files) {
            final var target = LocalTrees.resolve(local, RemoteFiles.relativeTo(remote, entry.path()));
            if (LocalTrees.exists(target)) {
                throw failure(
                        "nothing was downloaded: '" + target + "' already exists; pass --overwrite to replace it");
            }
        }
    }

    private record Attempt(RemoteFiles.ReadOutcome outcome, long bytes) {
    }

    private static final class CountingSink implements RemoteFiles.WindowSink {
        private final OutputStream out;
        private long bytes;

        CountingSink(OutputStream out) {
            this.out = out;
        }

        @Override
        public void accept(byte[] window) throws IOException {
            out.write(window);
            bytes += window.length;
        }
    }

    private long download(String path, Path file) {
        for (var attempt = 0; attempt <= RemoteFiles.READ_RESTARTS; attempt++) {
            final var result = downloadOnce(path, file, transfer.overwrite() || attempt > 0);
            if (result.outcome() == RemoteFiles.ReadOutcome.DONE) {
                return result.bytes();
            }
            if (result.outcome() == RemoteFiles.ReadOutcome.GONE) {
                deleteQuietly(file);
                err.println("note: " + path + " was not downloaded: it was deleted meanwhile");
                return -1;
            }
            err.println("note: " + path + " changed while downloading, starting it again");
        }
        throw failure(path + " kept changing while it was downloaded; nothing more was written");
    }

    private Attempt downloadOnce(String path, Path file, boolean replace) {
        try (var out = LocalTrees.create(file, replace)) {
            final var sink = new CountingSink(out);
            return new Attempt(RemoteFiles.read(connection, transfer.project(), path, sink), sink.bytes);
        } catch (IOException e) {
            throw failure("cannot write '" + file + "': " + e.getMessage());
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            LocalTrees.deleteIfExists(file);
        } catch (IOException ignored) {
        }
    }

    private static ClientException failure(String message) {
        return new ClientException(message, ClientException.FAILED);
    }
}
