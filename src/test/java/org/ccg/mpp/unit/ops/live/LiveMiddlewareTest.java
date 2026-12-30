package org.ccg.mpp.unit.ops.live;

import static org.ccg.mpp.unit.ops.live.LiveFixture.exposeLive;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.MiddlewareOperationHelper;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.req.InlineProcedure;
import org.ccg.mpp.ops.req.SaveMiddlewareRequest;
import org.ccg.mpp.ops.resp.SaveMiddlewareResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class LiveMiddlewareTest {
    private static final ListenManager listenManager = IocContainer.get(ListenManager.class);
    private static final String QUERY = "stream({collection: \"" + TestGlobals.COLL + "\", pipeline: []}, "
            + "{headers: {\"x-live\": \"yes\"}});";
    private final LiveStreams liveStreams = IocContainer.get(LiveStreams.class);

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
        LiveFixture.clearDefinitions();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        LiveFixture.restoreConfig();
        LiveFixture.clearDefinitions();
        exposeLive("feed", "/feed", QUERY);
    }

    @AfterEach
    void closeEverything() {
        liveStreams.closeAll();
    }

    private static void middleware(String name, MiddlewarePhase phase, String script) {
        final var request = new SaveMiddlewareRequest(TestGlobals.PROJECT, name, phase);
        request.setOrder(1);
        request.setProcedure(new InlineProcedure(name + "Mw",
                "import args from \"args\";\nimport { next, reject } from \"middleware\";\n" + script));
        assertInstanceOf(SaveMiddlewareResponse.class,
                MiddlewareOperationHelper.executeSave(request, LiveFixture.DEFINER));
    }

    @Test
    public void test_an_ingress_reject_never_opens_a_stream() throws Exception {
        final var before = liveStreams.openStreams();
        middleware("guard", MiddlewarePhase.INGRESS, "reject(401, {error: \"no\"});");
        final var response = LiveFixture.get("/feed", "");

        assertEquals(401, response.status());
        assertNull(response.stream());
        assertEquals(before, liveStreams.openStreams());
    }

    @Test
    public void test_an_egress_middleware_sees_no_body_and_keeps_the_stream() throws Exception {
        middleware("tag", MiddlewarePhase.EGRESS,
                "next({headers: {\"x-body-null\": String(args.response.body === null),"
                        + " \"x-saw\": args.response.headers[\"x-live\"]}});");
        final var running = LiveFixture.open("/feed");

        assertEquals("true", running.response().header("x-body-null"));
        assertEquals("yes", running.response().header("x-saw"));
        assertEquals("text/event-stream; charset=utf-8", running.response().header("Content-Type"));
        running.awaitText("data: ");
        running.close();
    }

    @Test
    public void test_an_egress_reject_answers_and_abandons_the_stream() throws Exception {
        final var before = liveStreams.openStreams();
        middleware("cut", MiddlewarePhase.EGRESS, "reject(403, \"denied\");");
        final var response = LiveFixture.get("/feed", "");

        assertEquals(403, response.status());
        assertEquals("denied", new String(response.body(), StandardCharsets.UTF_8));
        assertEquals(before, liveStreams.openStreams());
    }

    @Test
    public void test_an_egress_body_change_drops_the_stream() throws Exception {
        final var before = liveStreams.openStreams();
        middleware("swap", MiddlewarePhase.EGRESS, "next({body: \"replaced\"});");
        final var response = LiveFixture.get("/feed", "");

        assertEquals(200, response.status());
        assertNull(response.stream());
        assertEquals("text/plain; charset=utf-8", response.header("Content-Type"));
        assertEquals(before, liveStreams.openStreams());
    }
}
