package org.ccg.mpp.unit.ops.live;

import static org.ccg.mpp.unit.ops.live.LiveFixture.exposeLive;
import static org.ccg.mpp.unit.ops.live.LiveFixture.open;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.EntrypointOperationHelper;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.live.LiveStream;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.req.DeleteEntrypointRequest;
import org.ccg.mpp.ops.req.SaveEntrypointRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class LiveStreamsTest {
    private static final long STALL_MS = 50;
    private static final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private static final String QUERY = "stream({collection: \"" + TestGlobals.COLL + "\", pipeline: []});";
    private final LiveStreams liveStreams = IocContainer.get(LiveStreams.class);
    private final Configuration configuration = Configuration.getInstance();

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        LiveFixture.saveUsers();
        listenManager.startWorkers();
    }

    @AfterAll
    static void tearDown() throws Exception {
        listenManager.stopWorkers();
        LiveFixture.restoreConfig();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        LiveFixture.restoreConfig();
        LiveFixture.clearDefinitions();
        configuration.override(ConfigKey.LIVE_HEARTBEAT_INTERVAL_MS, "100");
    }

    @AfterEach
    void closeEverything() {
        liveStreams.closeAll();
    }

    private static LiveFixture.Running openFeed() throws Exception {
        exposeLive("feed", "/feed", QUERY);
        final var running = open("/feed");
        running.awaitText(": keep-alive");
        return running;
    }

    private static void assertClosedWithoutEnd(LiveFixture.Running running) throws InterruptedException {
        running.awaitEnd();
        assertFalse(running.text().contains("event: end"), running.text());
    }

    @Test
    public void test_a_heartbeat_keeps_a_current_stream_open() throws Exception {
        final var running = openFeed();
        running.awaitText(": keep-alive\n\n: keep-alive");

        assertFalse(running.ended());
        running.close();
    }

    @Test
    public void test_disabling_the_entrypoint_closes_its_streams() throws Exception {
        final var running = openFeed();
        final var request = new SaveEntrypointRequest(TestGlobals.PROJECT, "feed", "GET", "/feed");
        request.setProcedureName("feedProc");
        request.setLive(true);
        request.setEnabled(false);
        EntrypointOperationHelper.executeSave(request, LiveFixture.DEFINER);

        assertClosedWithoutEnd(running);
    }

    @Test
    public void test_saving_it_without_live_closes_its_streams() throws Exception {
        final var running = openFeed();
        final var request = new SaveEntrypointRequest(TestGlobals.PROJECT, "feed", "GET", "/feed");
        request.setProcedureName("feedProc");
        EntrypointOperationHelper.executeSave(request, LiveFixture.DEFINER);

        assertClosedWithoutEnd(running);
    }

    @Test
    public void test_deleting_the_entrypoint_closes_its_streams() throws Exception {
        final var running = openFeed();
        EntrypointOperationHelper.process(new DeleteEntrypointRequest(TestGlobals.PROJECT, "feed"),
                LiveFixture.DEFINER);

        assertClosedWithoutEnd(running);
    }

    @Test
    public void test_saving_the_procedure_again_closes_its_streams() throws Exception {
        final var running = openFeed();
        final var request = new SaveProcedureRequest(TestGlobals.PROJECT, "feedProc",
                "import { stream } from \"live\";\n" + QUERY + "\n");
        ProcedureOperationHelper.executeSave(request, LiveFixture.DEFINER);

        assertClosedWithoutEnd(running);
    }

    @Test
    public void test_counts_group_by_project_and_entrypoint() throws Exception {
        exposeLive("feed", "/feed", QUERY);
        exposeLive("other", "/other", QUERY);
        final var first = open("/feed");
        final var second = open("/feed");
        final var third = open("/other");

        assertEquals(Map.of("feed", 2, "other", 1), liveStreams.countsByProject().get(TestGlobals.PROJECT));
        assertEquals(2, liveStreams.closeMatching(TestGlobals.PROJECT, "feed"));
        first.awaitEnd();
        second.awaitEnd();
        assertEquals(1, liveStreams.closeMatching(null, null));
        third.awaitEnd();
        assertEquals(0, liveStreams.closeMatching("noSuchProject", null));
    }

    @Test
    public void test_the_sweep_closes_a_stream_whose_reader_stalled() throws Exception {
        configuration.override(ConfigKey.CLIENT_WRITE_STALL_TIMEOUT_MS, String.valueOf(STALL_MS));
        exposeLive("stuck", "/stuck", QUERY);
        final var response = LiveFixture.get("/stuck", "");
        final var stream = assertInstanceOf(LiveStream.class, response.stream());
        try (var output = new StalledOutput(); var peer = new LiveFixture.PeerInput()) {
            final var writer = Thread.ofVirtual().start(() -> {
                try {
                    stream.writeTo(output, peer, output::close);
                } catch (IOException ignored) {
                }
            });
            output.writing.await();
            Thread.sleep(STALL_MS * 4);

            assertEquals(1, liveStreams.sweep());
            assertTrue(writer.join(Duration.ofSeconds(10)));
            assertEquals(0, liveStreams.sweep());
            peer.hangUp();
        }
    }

    @Test
    public void test_the_sweep_leaves_streams_that_are_not_writing() throws Exception {
        configuration.override(ConfigKey.CLIENT_WRITE_STALL_TIMEOUT_MS, "1");
        final var running = openFeed();

        assertEquals(0, liveStreams.sweep());
        running.close();
    }

    @Test
    public void test_a_stopping_server_refuses_new_streams_and_ends_open_ones() throws Exception {
        final var running = openFeed();
        liveStreams.stopAndCloseAll();
        try {
            running.awaitEnd();
            final var refusal = liveStreams.reserve(TestGlobals.PROJECT);
            assertEquals(503, refusal.status());
            assertNotNull(refusal.header("Retry-After"));
        } finally {
            liveStreams.resume();
            running.close();
        }
        assertNull(liveStreams.reserve(TestGlobals.PROJECT));
        liveStreams.unreserve(TestGlobals.PROJECT);
    }

    @Test
    public void test_the_sweep_thread_starts_once_and_stops() {
        liveStreams.startSweep();
        liveStreams.startSweep();
        liveStreams.stopSweep();
        liveStreams.stopSweep();
    }

    private static final class StalledOutput extends OutputStream {
        private final CountDownLatch writing = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        @SuppressWarnings("NullableProblems")
        public void write(byte[] bytes, int offset, int length) throws IOException {
            writing.countDown();
            try {
                closed.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("closed");
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }
}
