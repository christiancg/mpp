package org.ccg.mpp.ops.site;

import java.io.IOException;
import java.io.OutputStream;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.ProjectFilePath;
import org.ccg.mpp.ex.ProjectFileException;
import org.ccg.mpp.fs.ProjectFileStore;
import org.ccg.mpp.http.HttpBody;

public final class ProjectFileBody implements HttpBody {
    private final ProjectFileStore store;
    private final String projectName;
    private final ProjectFilePath path;
    private final long version;
    private final long offset;
    private final long length;
    private final long waitMillis;

    public record Window(long offset, long length) {
    }

    public ProjectFileBody(ProjectFileStore store, String projectName, ProjectFilePath path, long version,
            Window window, long waitMillis) {
        this.store = store;
        this.projectName = projectName;
        this.path = path;
        this.version = version;
        this.offset = window.offset();
        this.length = window.length();
        this.waitMillis = waitMillis;
    }

    @Override
    public long length() {
        return length;
    }

    @Override
    public void writeTo(OutputStream out) throws IOException {
        var position = offset;
        final var end = offset + length;
        while (position < end) {
            final var count = (int) Math.min(Globals.HTTP_FILE_WINDOW_BYTES, end - position);
            final var bytes = window(position, count);
            out.write(bytes);
            position += bytes.length;
        }
    }

    private byte[] window(long position, int count) throws IOException {
        try {
            final var slice = store.read(projectName, path, position, count, waitMillis);
            if (slice.entry().version() != version) {
                throw new IOException(path + " in project '" + projectName + "' changed while it was being served");
            }
            if (slice.bytes().length == 0) {
                throw new IOException(path + " in project '" + projectName + "' shrank while it was being served");
            }
            return slice.bytes();
        } catch (ProjectFileException e) {
            throw new IOException(path + " in project '" + projectName + "' went away while it was being served", e);
        }
    }
}
