package org.ccg.mpp.unit.ops.live;

import static org.ccg.mpp.unit.ops.live.LiveFixture.exposeLive;
import static org.ccg.mpp.unit.ops.live.LiveFixture.open;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.ProjectStatsHelper;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.live.LiveStream;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.req.CloseLiveStreamsRequest;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.ops.resp.CloseLiveStreamsResponse;
import org.ccg.mpp.ops.resp.GetProjectStatsResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class CloseLiveStreamsTest {
    private static final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private static final String QUERY = "stream({collection: \"" + TestGlobals.COLL + "\", pipeline: []});";
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final LiveStreams liveStreams = IocContainer.get(LiveStreams.class);
    private final Cache cache = IocContainer.get(Cache.class);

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
        exposeLive("orders", "/orders", QUERY);
        exposeLive("items", "/items", QUERY);
    }

    @AfterEach
    void closeEverything() {
        liveStreams.closeAll();
    }

    private static CloseLiveStreamsRequest request(String project, String entrypoint) {
        return new CloseLiveStreamsRequest(project, entrypoint);
    }

    private boolean allowed(String user, CloseLiveStreamsRequest request) {
        return AuthorizationChecker.check(request, cache.getAdminUserEntry(user)).isAllowed();
    }

    @Test
    public void test_closing_one_entrypoint_leaves_the_others_open() throws Exception {
        final var orders = open("/orders");
        final var items = open("/items");
        orders.awaitText("data: ");
        items.awaitText("data: ");

        final var response = processor.processMessage(request(TestGlobals.PROJECT, "orders"));
        assertEquals(1, assertInstanceOf(CloseLiveStreamsResponse.class, response).getClosedCount());
        orders.awaitEnd();
        assertTrue(orders.text().contains(LiveStream.CLOSED_BY_OPERATOR), orders.text());
        assertFalse(items.ended());

        final var all = processor.processMessage(request(TestGlobals.PROJECT, null));
        assertEquals(1, ((CloseLiveStreamsResponse) all).getClosedCount());
        items.awaitEnd();
        open("/orders").close();
    }

    @Test
    public void test_an_unknown_entrypoint_closes_nothing_and_an_unknown_project_is_404() {
        assertEquals(0,
                ((CloseLiveStreamsResponse) processor.processMessage(request(TestGlobals.PROJECT, "noSuchEntrypoint")))
                        .getClosedCount());
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                processor.processMessage(request("noSuchProject", null)).getErrorCode());
        assertEquals(0, ((CloseLiveStreamsResponse) processor.processMessage(request(null, null))).getClosedCount());
    }

    @Test
    public void test_names_are_validated() {
        assertTrue(RequestValidator.validate(request(TestGlobals.PROJECT, null)).isValid());
        assertTrue(RequestValidator.validate(request(TestGlobals.PROJECT, "orders")).isValid());
        assertTrue(RequestValidator.validate(request(null, null)).isValid());
        assertEquals(ErrorCode.VALIDATION_ERROR, RequestValidator.validate(request(null, "orders")).getErrorCode());
        assertFalse(RequestValidator.validate(request("a b", null)).isValid());
        assertFalse(RequestValidator.validate(request(TestGlobals.PROJECT, "../x")).isValid());
        assertFalse(RequestValidator.validate(request("admin", null)).isValid());
    }

    @Test
    public void test_managers_may_close_and_readers_may_not() {
        final var project = request(TestGlobals.PROJECT, "orders");

        assertTrue(allowed(LiveFixture.DEFINER, project));
        assertTrue(allowed(LiveFixture.MANAGER, project));
        assertFalse(allowed(LiveFixture.READER, project));
        assertTrue(allowed(LiveFixture.DEFINER, request(null, null)));
        assertFalse(allowed(LiveFixture.MANAGER, request(null, null)));
    }

    @Test
    public void test_stats_show_project_streams_to_managers_only() throws Exception {
        final var first = open("/orders");
        final var second = open("/orders");
        first.awaitText("data: ");
        second.awaitText("data: ");

        final var managed = projectStats(LiveFixture.MANAGER).get("liveStreams").asJsonObject();
        assertEquals(2.0, managed.get("open").asJsonNumber().doubleValue());
        final var entrypoints = managed.get("entrypoints").asJsonArray();
        assertEquals(1, entrypoints.size());
        assertEquals("orders", entrypoints.get(0).asJsonObject().get("name").asJsonString().getValue());
        assertNull(projectStats(LiveFixture.READER).get("liveStreams"));

        final var adminStats = stats(LiveFixture.DEFINER);
        final var node = adminStats.get("liveStreams").asJsonObject();
        assertEquals(liveStreams.openStreams(), node.get("open").asJsonNumber().doubleValue());
        assertEquals(10_000.0, node.get("capacity").asJsonNumber().doubleValue());
        assertNull(stats(LiveFixture.MANAGER).get("liveStreams"));
    }

    @Test
    public void test_stats_with_no_open_stream_count_zero() {
        final var managed = projectStats(LiveFixture.DEFINER).get("liveStreams").asJsonObject();

        assertEquals(0.0, managed.get("open").asJsonNumber().doubleValue());
        assertEquals(0, managed.get("entrypoints").asJsonArray().size());
    }

    private static JsonObject stats(String user) {
        return assertInstanceOf(GetProjectStatsResponse.class, ProjectStatsHelper.processGetProjectStats(user))
                .getStats();
    }

    private static JsonObject projectStats(String user) {
        for (final var project : stats(user).get("projects").asJsonArray()) {
            if (TestGlobals.PROJECT.equals(project.asJsonObject().get("name").asJsonString().getValue())) {
                return project.asJsonObject();
            }
        }
        throw new AssertionError("no stats for " + TestGlobals.PROJECT);
    }
}
