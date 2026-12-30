package org.ccg.mpp.unit.ops.live;

import static org.ccg.mpp.unit.ops.live.LiveFixture.exposeLive;
import static org.ccg.mpp.unit.ops.live.LiveFixture.open;
import static org.ccg.mpp.unit.ops.live.LiveFixture.save;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.live.LiveStream;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class LiveEntrypointServingTest {
    private static final ListenManager listenManager = IocContainer.get(ListenManager.class);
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
    }

    @AfterEach
    void closeEverything() {
        liveStreams.closeAll();
    }

    static String byId(String id) {
        return "{collection: \"" + TestGlobals.COLL + "\", pipeline: [{type: \"FILTER\", operator: {fieldOperatorType:"
                + " \"EQUALS\", field: \"_id\", value: \"" + id + "\"}}]}";
    }

    @Test
    public void test_a_single_query_streams_its_results_and_every_change() throws Exception {
        save("one", "paid");
        exposeLive("status", "/status", "stream(" + byId("one") + ");");
        final var running = open("/status");

        assertEquals("text/event-stream; charset=utf-8", running.response().header("Content-Type"));
        assertEquals("no-cache", running.response().header("Cache-Control"));
        running.awaitText("\"paid\"");
        assertTrue(running.text().startsWith("retry: "), running.text());
        assertTrue(running.text().contains("id: message."), running.text());
        assertFalse(running.text().contains("event:"), running.text());

        save("one", "shipped");
        running.awaitText("\"shipped\"");
        assertEquals(2, running.count("data: "));
        running.close();
    }

    @Test
    public void test_named_queries_arrive_as_their_own_events() throws Exception {
        save("a1", "x");
        save("b1", "y");
        exposeLive("pair", "/pair", "stream({first: " + byId("a1") + ", second: " + byId("b1") + "});");
        final var running = open("/pair");

        running.awaitText("event: first\ndata: [{\"_id\":\"a1\"");
        running.awaitText("event: second\ndata: [{\"_id\":\"b1\"");
        assertTrue(running.text().contains("id: first."), running.text());
        running.close();
    }

    @Test
    public void test_a_matching_last_event_id_skips_only_the_first_event() throws Exception {
        save("resume", "old");
        exposeLive("resume", "/resume", "stream(" + byId("resume") + ");");
        final var first = open("/resume");
        first.awaitText("\n\nid: message.");
        first.awaitText("data: ");
        final var text = first.text();
        final var id = text.substring(text.indexOf("id: ") + 4, text.indexOf('\n', text.indexOf("id: ")));
        first.close();

        final var second = open("/resume", "Last-Event-ID: " + id + "\r\n");
        save("resume", "new");
        second.awaitText("\"new\"");
        assertEquals(1, second.count("data: "), second.text());
        second.close();
    }

    @Test
    public void test_a_procedure_that_never_streams_answers_like_any_entrypoint() throws Exception {
        final var before = liveStreams.openStreams();
        exposeLive("refuse", "/refuse", "return {status: 401, body: {error: \"no\"}};");
        final var response = LiveFixture.get("/refuse", "");

        assertEquals(401, response.status());
        assertNull(response.stream());
        assertEquals(before, liveStreams.openStreams());
    }

    @Test
    public void test_a_failing_run_after_stream_answers_500_and_leaks_nothing() throws Exception {
        final var streams = liveStreams.openStreams();
        final var retained = listenManager.retainedBytes();
        exposeLive("boom", "/boom", "stream(" + byId("x") + ");\nthrow new Error(\"late\");");
        exposeLive("twice", "/twice", "stream(" + byId("x") + ");\nstream(" + byId("x") + ");");
        exposeLive("badQuery", "/bad", "stream({collection: \"noSuchColl\", pipeline: []});");

        assertEquals(500, LiveFixture.get("/boom", "").status());
        assertEquals(500, LiveFixture.get("/twice", "").status());
        assertEquals(500, LiveFixture.get("/bad", "").status());
        assertEquals(streams, liveStreams.openStreams());
        assertEquals(retained, listenManager.retainedBytes());
    }

    @Test
    public void test_a_query_outside_the_project_or_failing_validation_never_opens() throws Exception {
        final var streams = liveStreams.openStreams();
        final var retained = listenManager.retainedBytes();
        exposeLive("admins", "/admins", "stream({project: \"admin\", collection: \"users\", pipeline: []});");
        exposeLive("own", "/own", "stream({project: \"" + TestGlobals.PROJECT + "\", collection: \"" + TestGlobals.COLL
                + "\", pipeline: []});");
        exposeLive("unsorted", "/unsorted", "stream({collection: \"" + TestGlobals.COLL
                + "\", pipeline: [{type: \"SORT\", sortFieldName: \"a\"}]});");

        assertEquals(500, LiveFixture.get("/admins", "").status());
        assertEquals(500, LiveFixture.get("/unsorted", "").status());
        assertEquals(streams, liveStreams.openStreams());
        assertEquals(retained, listenManager.retainedBytes());
        final var own = open("/own");
        own.awaitText("data: ");
        own.close();
    }

    @Test
    public void test_a_non_live_entrypoint_cannot_import_the_live_module() throws Exception {
        LiveFixture.expose("plain", "/plain", "import { stream } from \"live\";\nreturn 1;", false);

        assertEquals(500, LiveFixture.get("/plain", "").status());
    }

    @Test
    public void test_while_ends_the_stream_when_its_query_comes_back_empty() throws Exception {
        save("session", "open");
        save("watched", "v1");
        exposeLive("guarded", "/guarded", "stream(" + byId("watched") + ", {while: " + byId("session") + "});");
        final var running = open("/guarded");
        running.awaitText("\"v1\"");

        LiveFixture.deleteSession();
        running.awaitText("event: end\ndata: {\"name\":\"message\",\"reason\":\"" + LiveStream.WHILE_ENDED + "\"}");
        running.awaitEnd();
        assertFalse(running.text().contains("\"_id\":\"session\""), running.text());
    }

    @Test
    public void test_an_empty_while_at_open_ends_at_once() throws Exception {
        exposeLive("gone", "/gone", "stream(" + byId("x") + ", {while: " + byId("missingSession") + "});");
        final var running = open("/gone");

        running.awaitText("event: end");
        running.awaitEnd();
        assertFalse(running.text().contains("id: "), running.text());
        assertTrue(running.text().contains("\"name\":\"message\""), running.text());
    }

    @Test
    public void test_an_operator_close_sends_end_and_counts_the_stream() throws Exception {
        exposeLive("closing", "/closing", "stream({one: " + byId("x") + ", two: " + byId("y") + "});");
        final var running = open("/closing");
        running.awaitText("event: two");

        assertEquals(1, liveStreams.closeMatching(TestGlobals.PROJECT, "closing"));
        running.awaitEnd();
        assertEquals(2, running.count("event: end"));
        assertTrue(running.text().contains(LiveStream.CLOSED_BY_OPERATOR), running.text());
        assertEquals(0, liveStreams.closeMatching(TestGlobals.PROJECT, "closing"));
    }

    @Test
    public void test_a_hung_up_peer_releases_the_stream() throws Exception {
        final var before = liveStreams.openStreams();
        exposeLive("tab", "/tab", "stream(" + byId("x") + ");");
        final var running = open("/tab");
        assertEquals(before + 1, liveStreams.openStreams());

        running.hangUp();
        running.awaitEnd();
        assertEquals(before, liveStreams.openStreams());
    }

    @Test
    public void test_the_lifetime_closes_without_an_end_event() throws Exception {
        configuration.override(ConfigKey.LIVE_STREAM_LIFETIME_MS, "300");
        exposeLive("short", "/short", "stream(" + byId("x") + ");");
        final var running = open("/short");

        running.awaitEnd();
        assertFalse(running.text().contains("event: end"), running.text());
    }

    @Test
    public void test_a_redeploy_closes_the_stream_at_the_next_heartbeat() throws Exception {
        configuration.override(ConfigKey.LIVE_HEARTBEAT_INTERVAL_MS, "100");
        exposeLive("deployed", "/deployed", "stream(" + byId("x") + ");");
        final var running = open("/deployed");
        running.awaitText(": keep-alive");

        exposeLive("deployed", "/deployed", "stream(" + byId("y") + ");");
        running.awaitEnd();
        assertFalse(running.text().contains("event: end"), running.text());
    }

    @Test
    public void test_a_first_result_over_the_event_limit_answers_500() throws Exception {
        save("big", "a".repeat(200));
        configuration.override(ConfigKey.LIVE_MAX_EVENT_BYTES, "64");
        exposeLive("big", "/big", "stream(" + byId("big") + ");");

        final var response = LiveFixture.get("/big", "");
        assertEquals(500, response.status(), () -> new String(response.body(), StandardCharsets.UTF_8));
    }

    @Test
    public void test_a_later_result_over_the_event_limit_closes_without_end() throws Exception {
        save("grows", "s");
        configuration.override(ConfigKey.LIVE_MAX_EVENT_BYTES, "200");
        exposeLive("grows", "/grows", "stream(" + byId("grows") + ");");
        final var running = open("/grows");
        running.awaitText("\"s\"");

        save("grows", "b".repeat(400));
        running.awaitEnd();
        assertFalse(running.text().contains("event: end"), running.text());
    }

    @Test
    public void test_the_server_and_project_caps_refuse_with_retry_after() throws Exception {
        exposeLive("capped", "/capped", "stream(" + byId("x") + ");");
        configuration.override(ConfigKey.MAX_LIVE_STREAMS, "0");
        final var off = LiveFixture.get("/capped", "");
        assertEquals(503, off.status());
        assertEquals("3", off.header("Retry-After"));

        configuration.override(ConfigKey.MAX_LIVE_STREAMS, "10000");
        configuration.override(ConfigKey.MAX_LIVE_STREAMS_PER_PROJECT, "1");
        final var refusedBefore = liveStreams.refusedStreams();
        final var first = open("/capped");
        assertEquals(503, LiveFixture.get("/capped", "").status());
        assertEquals(refusedBefore + 1, liveStreams.refusedStreams());

        first.close();
        open("/capped").close();
    }
}
