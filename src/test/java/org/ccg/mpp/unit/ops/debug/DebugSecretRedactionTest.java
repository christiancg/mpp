package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.ADMIN;
import static org.ccg.mpp.unit.ops.debug.DebugFixture.attach;
import static org.ccg.mpp.unit.ops.debug.DebugFixture.client;
import static org.ccg.mpp.unit.ops.debug.DebugFixture.control;
import static org.ccg.mpp.unit.ops.debug.DebugFixture.runIdOf;
import static org.ccg.mpp.unit.ops.debug.DebugFixture.send;
import static org.ccg.mpp.unit.ops.debug.DebugFixture.setUpServer;
import static org.ccg.mpp.unit.ops.debug.DebugFixture.tearDownServer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.RunScriptRequest;
import org.ccg.mpp.ops.resp.RunScriptResponse;
import org.ccg.mpp.ops.resp.SaveResourceResponse;
import org.ccg.mpp.test.ResourceFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugSecretRedactionTest {
    @BeforeAll
    static void setUp() throws Exception {
        setUpServer();
        ResourceFixtures.installKey();
        ResourceFixtures.clear(TestGlobals.PROJECT);
        assertInstanceOf(SaveResourceResponse.class,
                ResourceFixtures.save(TestGlobals.PROJECT, "stripeKey", "secret", "\"sk_live_12345\""));
    }

    @AfterAll
    static void tearDown() throws Exception {
        ResourceFixtures.clear(TestGlobals.PROJECT);
        ResourceFixtures.restoreKey();
        tearDownServer();
    }

    @Test
    public void test_the_debugger_sees_a_masked_console_line() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var caller = client(ADMIN);
        final var script = new RunScriptRequest(TestGlobals.PROJECT, """
                import resources from 'resources';
                const key = resources.get('stripeKey');
                debugger;
                console.log('charging with ' + key);
                return 1;
                """, null);

        final var run = CompletableFuture.supplyAsync(() -> send(caller, script));
        final var stopped = debugger.frames().nextEvent("stopped");
        control(debugger, sessionId, runIdOf(stopped), "CONTINUE");

        final var response = run.get(15, TimeUnit.SECONDS);
        assertEquals(OperationStatus.OK, response.getStatus(), response.getMessage());
        assertEquals(List.of("charging with [secret:stripeKey]"),
                assertInstanceOf(RunScriptResponse.class, response).getLogs());
        final var output = debugger.frames().nextEvent("output");
        assertEquals("console", output.get("category").asJsonString().getValue());
        assertEquals("charging with [secret:stripeKey]", output.get("text").asJsonString().getValue());
    }
}
