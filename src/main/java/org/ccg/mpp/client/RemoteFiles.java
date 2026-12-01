package org.ccg.mpp.client;

import java.io.IOException;
import java.io.Serial;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;

final class RemoteFiles {
    static final int READ_RESTARTS = 3;

    enum ReadOutcome {
        DONE, CHANGED, GONE
    }

    record Entry(String path, boolean folder) {
    }

    static final class Refused extends ClientException {
        @Serial
        private static final long serialVersionUID = 1L;
        private final String errorCode;

        Refused(JsonObject request, JsonObject reply) {
            super(Connection.refused(request, reply).getMessage(), ClientException.FAILED);
            this.errorCode = Connection.errorCodeOf(reply);
        }

        String errorCode() {
            return errorCode;
        }
    }

    @FunctionalInterface
    interface WindowSink {
        void accept(byte[] window) throws IOException;
    }

    private RemoteFiles() {
    }

    static Optional<List<Entry>> list(Connection connection, String project, String folder) {
        final var entries = new ArrayList<Entry>();
        String after = null;
        do {
            final var request = FileRequests.listFiles(project, folder, after);
            final var reply = connection.send(request);
            if (FileRequests.NO_SUCH_FILE.equals(Connection.errorCodeOf(reply))) {
                return Optional.empty();
            }
            if (!Connection.isOk(reply)) {
                throw new Refused(request, reply);
            }
            for (final var entry : DumpScope.objectsOf(reply, FileRequests.ENTRIES)) {
                entries.add(new Entry(Connection.stringOf(entry, FileRequests.PATH),
                        FileRequests.DIRECTORY.equals(Connection.stringOf(entry, FileRequests.KIND))));
            }
            after = Connection.stringOf(reply, FileRequests.NEXT);
        } while (after != null);
        return Optional.of(entries);
    }

    static ReadOutcome read(Connection connection, String project, String path, WindowSink sink) throws IOException {
        String version = null;
        var offset = 0L;
        while (true) {
            final var request = FileRequests.readFile(project, path, offset, StagedWrite.CHUNK_BYTES);
            final var reply = connection.send(request);
            if (FileRequests.NO_SUCH_FILE.equals(Connection.errorCodeOf(reply))) {
                return ReadOutcome.GONE;
            }
            if (!Connection.isOk(reply)) {
                throw Connection.refused(request, reply);
            }
            final var windowVersion = Connection.stringOf(reply, FileRequests.VERSION);
            if (version != null && !Objects.equals(version, windowVersion)) {
                return ReadOutcome.CHANGED;
            }
            version = windowVersion;
            final var content = Connection.stringOf(reply, FileRequests.CONTENT);
            final var window = content == null ? new byte[0] : Base64.getDecoder().decode(content);
            sink.accept(window);
            offset += window.length;
            if (JsonBoolean.TRUE.equals(reply.get(FileRequests.EOF)) || window.length == 0) {
                return ReadOutcome.DONE;
            }
        }
    }

    static String relativeTo(String folder, String path) {
        final var prefix = folder.endsWith("/") ? folder : folder + "/";
        return path.startsWith(prefix) ? path.substring(prefix.length()) : path.substring(1);
    }
}
