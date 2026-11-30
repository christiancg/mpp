package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.unit.ops.StaticSiteFixture.PROJECT;
import static org.ccg.mpp.unit.ops.StaticSiteFixture.write;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.ProjectFilePath;
import org.ccg.mpp.fs.ProjectFileStore;
import org.ccg.mpp.ops.files.FileOperationHelper;
import org.ccg.mpp.ops.req.DeleteFileRequest;
import org.ccg.mpp.ops.site.ProjectFileBody;
import org.ccg.mpp.test.ProjectFilesFixture;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ProjectFileBodyTest {
    private static final String NAME = "/big.bin";
    private static final int SIZE = Globals.HTTP_FILE_WINDOW_BYTES + 1000;
    private static final long WAIT_MILLIS = 1000;
    private ProjectFileStore store;
    private ProjectFilePath path;

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void start() throws Exception {
        store = ProjectFilesFixture.start();
        path = ProjectFilePath.parse(NAME);
        write(NAME, content((byte) 1));
    }

    @AfterEach
    void stop() {
        ProjectFilesFixture.stop();
    }

    private static byte[] content(byte value) {
        final var bytes = new byte[SIZE];
        Arrays.fill(bytes, value);
        return bytes;
    }

    private ProjectFileBody body(long offset, long length) throws IOException {
        final var version = store.stat(PROJECT, path).version();
        return new ProjectFileBody(store, PROJECT, path, version, new ProjectFileBody.Window(offset, length),
                WAIT_MILLIS);
    }

    @Test
    public void test_a_file_over_one_window_streams_whole() throws Exception {
        final var body = body(0, SIZE);
        final var out = new ByteArrayOutputStream();
        body.writeTo(out);
        assertEquals(SIZE, body.length());
        assertArrayEquals(content((byte) 1), out.toByteArray());
    }

    @Test
    public void test_a_window_streams_only_its_slice() throws Exception {
        final var out = new ByteArrayOutputStream();
        body(SIZE - 10, 10).writeTo(out);
        assertEquals(10, out.size());
    }

    @Test
    public void test_a_rewrite_after_the_first_window_cuts_the_body() throws Exception {
        final var body = body(0, SIZE);
        try (var out = new RewritingOutput()) {
            final var refused = assertThrows(IOException.class, () -> body.writeTo(out));
            assertTrue(refused.getMessage().contains("changed while it was being served"), refused.getMessage());
            assertEquals(Globals.HTTP_FILE_WINDOW_BYTES, out.size());
        }
    }

    @Test
    public void test_a_shrunk_or_deleted_file_cuts_the_body() throws Exception {
        final var body = body(0, SIZE);
        write(NAME, new byte[]{1});
        assertThrows(IOException.class, () -> body.writeTo(new ByteArrayOutputStream()));
        final var stale = body(0, SIZE);
        final var delete = new DeleteFileRequest(PROJECT);
        delete.setPath(NAME);
        FileOperationHelper.process(delete);
        assertThrows(IOException.class, () -> stale.writeTo(new ByteArrayOutputStream()));
    }

    private static final class RewritingOutput extends OutputStream {
        private int size;

        @Override
        public void write(int b) {
            size++;
            if (size == Globals.HTTP_FILE_WINDOW_BYTES) {
                StaticSiteFixture.write(NAME, content((byte) 2));
            }
        }

        int size() {
            return size;
        }
    }
}
