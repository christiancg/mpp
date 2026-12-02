package org.ccg.mpp.client;

import java.io.IOException;
import java.io.InputStream;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.utils.StagingPaths;

public final class StagedWrite {
    static final int CHUNK_BYTES = 3 * 1024 * 1024;
    private static final String CREATE = "CREATE";
    private static final String APPEND = "APPEND";

    @FunctionalInterface
    public interface RequestSink {
        void accept(JsonObject request) throws IOException;
    }

    private final String project;
    private final String path;
    private final String sibling;
    private final RequestSink sink;
    private boolean started;
    private long written;

    public StagedWrite(String project, String path, RequestSink sink) {
        this.project = project;
        this.path = path;
        this.sibling = StagingPaths.uploadSiblingOf(path);
        this.sink = sink;
    }

    void append(byte[] chunk) throws IOException {
        sink.accept(FileRequests.writeFile(project, sibling, chunk, started ? APPEND : CREATE));
        started = true;
        written += chunk.length;
    }

    long commit() throws IOException {
        if (!started) {
            append(new byte[0]);
        }
        sink.accept(FileRequests.moveFile(project, sibling, path));
        return written;
    }

    public void abandon() throws IOException {
        if (started) {
            sink.accept(FileRequests.deleteFile(project, sibling));
        }
    }

    public long copy(InputStream content) throws IOException {
        while (true) {
            final var chunk = content.readNBytes(CHUNK_BYTES);
            if (chunk.length == 0 && started) {
                return commit();
            }
            append(chunk);
            if (chunk.length < CHUNK_BYTES) {
                return commit();
            }
        }
    }
}
