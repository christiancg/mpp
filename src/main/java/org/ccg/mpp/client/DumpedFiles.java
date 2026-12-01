package org.ccg.mpp.client;

import java.io.IOException;
import java.io.PrintStream;
import java.util.List;

final class DumpedFiles {
    private static final String ROOT = "/";
    private static final String FORBIDDEN = "403-1";

    private final Connection connection;
    private final StagedWrite.RequestSink sink;
    private final PrintStream err;

    DumpedFiles(Connection connection, StagedWrite.RequestSink sink, PrintStream err) {
        this.connection = connection;
        this.sink = sink;
        this.err = err;
    }

    void dump(String project) throws IOException {
        final List<RemoteFiles.Entry> entries;
        try {
            entries = RemoteFiles.list(connection, project, ROOT).orElse(List.of());
        } catch (RemoteFiles.Refused refused) {
            if (FORBIDDEN.equals(refused.errorCode())) {
                err.println("note: the files of " + project + " were not dumped: " + refused.getMessage());
                return;
            }
            throw refused;
        }
        var files = 0;
        var bytes = 0L;
        for (final var entry : entries) {
            if (entry.folder()) {
                sink.accept(FileRequests.makeDirectory(project, entry.path()));
                continue;
            }
            final var written = dumpFile(project, entry.path());
            if (written >= 0) {
                files++;
                bytes += written;
            }
        }
        err.println(project + ": " + files + " files, " + bytes + " bytes");
    }

    private long dumpFile(String project, String path) throws IOException {
        for (var attempt = 0; attempt <= RemoteFiles.READ_RESTARTS; attempt++) {
            final var write = new StagedWrite(project, path, sink);
            final var outcome = RemoteFiles.read(connection, project, path, write::append);
            if (outcome == RemoteFiles.ReadOutcome.DONE) {
                return write.commit();
            }
            write.abandon();
            if (outcome == RemoteFiles.ReadOutcome.GONE) {
                err.println("note: " + project + ":" + path + " was not dumped: it was deleted meanwhile");
                return -1;
            }
        }
        throw new ClientException(project + ":" + path + " kept changing while it was dumped", ClientException.FAILED);
    }
}
