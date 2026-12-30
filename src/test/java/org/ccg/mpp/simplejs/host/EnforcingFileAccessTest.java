package org.ccg.mpp.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.UUID;
import org.ccg.mpp.cluster.ClusterConfig;
import org.ccg.mpp.cluster.ClusterRouter;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.FileEncoding;
import org.ccg.mpp.data.FileWriteMode;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.WriteFileRequest;
import org.ccg.mpp.ops.resp.ReadFileResponse;
import org.ccg.mpp.ops.resp.WriteFileResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.unit.simplejs.builtins.fs.FsTestSupport;
import org.ccg.mpp.utils.StagingPaths;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

public class EnforcingFileAccessTest {
    private static final Configuration configuration = Configuration.getInstance();
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final ScriptSession NO_SESSION = new ScriptSession() {
        @Override
        public UUID sessionClientId() {
            return null;
        }

        @Override
        public void assertSessionThread() {
        }
    };

    @BeforeAll
    static void setUp() throws Exception {
        FsTestSupport.setUpServer();
    }

    @AfterAll
    static void tearDown() throws Exception {
        FsTestSupport.tearDownServer();
    }

    @BeforeEach
    void start() throws Exception {
        FsTestSupport.startFiles();
    }

    @AfterEach
    void stop() {
        configuration.override(ConfigKey.MAX_REQUEST_BYTES, ConfigKey.MAX_REQUEST_BYTES.defaultValue());
        FsTestSupport.stopFiles();
    }

    private static ReadFileResponse window(String version, String text, boolean eof) {
        return new ReadFileResponse("/f", version, 4, 0,
                Base64.getEncoder().encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                FileEncoding.BASE64, eof);
    }

    private static EnforcingFileAccess scripted(ReadFileResponse... windows) {
        final var requests = mock(ScriptRequestDispatch.class);
        when(requests.scopedProject()).thenReturn(TestGlobals.PROJECT);
        final var queue = new ArrayDeque<>(java.util.List.of(windows));
        when(requests.send(any(), any(), any())).thenAnswer(_ -> queue.poll());
        return new EnforcingFileAccess(requests);
    }

    @Test
    public void test_a_read_restarts_when_the_version_moves_between_windows() {
        final var charged = new ArrayList<Long>();
        final var read = scripted(window("1", "ab", false), window("2", "cd", true), window("2", "ab", false),
                window("2", "cd", true)).read("/f", charged::add);
        assertEquals("abcd", new String(read.bytes(), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("2", read.version());
        assertEquals(java.util.List.of(2L, 2L, 2L), charged);
    }

    @Test
    public void test_a_read_that_keeps_moving_is_ebusy() {
        final var windows = new ArrayList<ReadFileResponse>();
        for (var attempt = 0; attempt <= EnforcingFileAccess.READ_RESTARTS; attempt++) {
            windows.add(window("v" + attempt, "ab", false));
            windows.add(window("w" + attempt, "cd", true));
        }
        final var failure = assertThrows(FileAccessException.class,
                () -> scripted(windows.toArray(ReadFileResponse[]::new)).read("/f", _ -> {
                }));
        assertEquals("EBUSY", failure.systemCode());
    }

    @Test
    public void test_an_empty_window_before_the_end_is_eio() {
        final var failure = assertThrows(FileAccessException.class,
                () -> scripted(window("1", "", false)).read("/f", _ -> {
                }));
        assertEquals("EIO", failure.systemCode());
    }

    @Test
    public void test_the_upload_sibling_is_hidden_and_fits_a_segment() {
        final var sibling = StagingPaths.uploadSiblingOf("/dir/name.txt");
        assertTrue(sibling.matches("/dir/\\.name\\.txt\\.upload-[0-9a-f]{8}"), sibling);
        final var longName = "n".repeat(Globals.FILE_SEGMENT_MAX_CHARS);
        final var trimmed = StagingPaths.uploadSiblingOf("/" + longName);
        assertEquals(Globals.FILE_SEGMENT_MAX_CHARS, trimmed.length() - 1);
    }

    @Test
    public void test_a_chunk_leaves_room_for_the_base64_envelope() {
        configuration.override(ConfigKey.MAX_REQUEST_BYTES, "8kb");
        final var chunk = scripted().chunkBytes();
        assertEquals((8192 - EnforcingFileAccess.ENVELOPE_BYTES) / 4 * 3, chunk);
        configuration.override(ConfigKey.MAX_REQUEST_BYTES, "100");
        assertEquals(3, scripted().chunkBytes());
    }

    private static ScriptRequestDispatch clustered(int triggerDepth, ClusterRouter router, OperationProcessor local)
            throws Exception {
        final var dispatch = new ScriptRequestDispatch(FsTestSupport.WRITER, null, TestGlobals.PROJECT, triggerDepth,
                NO_SESSION);
        final var config = mock(ClusterConfig.class);
        when(config.isEnabled()).thenReturn(true);
        TestUtils.setPrivateField(dispatch, "clusterConfig", config);
        TestUtils.setPrivateField(dispatch, "clusterRouter", router);
        if (local != null) {
            TestUtils.setPrivateField(dispatch, "operationProcessor", local);
        }
        return dispatch;
    }

    @Test
    public void test_base64_only_on_the_forwarded_hop_and_the_trigger_depth_travels() throws Exception {
        final var router = mock(ClusterRouter.class);
        when(router.ownsProjectFiles(TestGlobals.PROJECT)).thenReturn(false);
        final var forwarded = ArgumentCaptor.forClass(String.class);
        final var request = ArgumentCaptor.forClass(OperationRequest.class);
        when(router.forward(request.capture(), forwarded.capture(), anyBoolean(), anyString(), any()))
                .thenReturn(eJson.toJson(new WriteFileResponse("/hop.bin", "7", 3)));
        new EnforcingFileAccess(clustered(2, router, null)).write("/hop.bin", new byte[]{1, 2, 3},
                FileWriteMode.REPLACE);
        final var sent = eJson.fromJson(forwarded.getValue(), WriteFileRequest.class);
        assertEquals("AQID", sent.getContent());
        assertEquals(FileEncoding.BASE64, sent.getEncoding());
        assertEquals(2, request.getValue().getTriggerDepth());
        assertNull(((WriteFileRequest) request.getValue()).getContent());
    }

    @Test
    public void test_the_owner_keeps_raw_bytes_in_process_and_never_forwards() throws Exception {
        final var router = mock(ClusterRouter.class);
        when(router.ownsProjectFiles(TestGlobals.PROJECT)).thenReturn(true);
        final var local = mock(OperationProcessor.class);
        final var processed = ArgumentCaptor.forClass(OperationRequest.class);
        when(local.processMessage(processed.capture(), any())).thenReturn(new WriteFileResponse("/raw.bin", "1", 2));
        new EnforcingFileAccess(clustered(0, router, local)).write("/raw.bin", new byte[]{9, 8}, FileWriteMode.CREATE);
        verify(router, never()).forward(any(), any(), anyBoolean(), any(), any());
        final var write = assertInstanceOf(WriteFileRequest.class, processed.getValue());
        assertArrayEquals(new byte[]{9, 8}, write.getRawContent());
        assertNull(write.getContent());
        assertEquals(FileWriteMode.CREATE, write.getMode());
        assertEquals(Boolean.FALSE, write.getCreateParents());
    }

    @Test
    public void test_a_refusal_maps_to_a_system_code() {
        final var dispatch = new ScriptRequestDispatch(FsTestSupport.READER, null, TestGlobals.PROJECT, 0, NO_SESSION);
        final var files = new EnforcingFileAccess(dispatch);
        final var forbidden = assertThrows(FileAccessException.class,
                () -> files.write("/x", new byte[0], FileWriteMode.REPLACE));
        assertEquals("EACCES", forbidden.systemCode());
        final var invalid = assertThrows(FileAccessException.class, () -> files.stat("/a*b"));
        assertNull(invalid.systemCode());
        assertEquals("400-51", invalid.errorCode());
        final var unknown = new EnforcingFileAccess(
                new ScriptRequestDispatch("nobody-at-all", null, TestGlobals.PROJECT, 0, NO_SESSION));
        assertEquals("EACCES", assertThrows(FileAccessException.class, () -> unknown.stat("/x")).systemCode());
        assertTrue(files.permits("/x", false));
        assertFalse(files.permits("/x", true));
    }
}
