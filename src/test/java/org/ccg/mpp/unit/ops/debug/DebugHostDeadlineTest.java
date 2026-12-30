package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.SaveTriggerRequest;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugHostDeadlineTest {
    private static final String BEFORE_TRIGGER = """
            export default function (document, context) {
                const total = document.qty * 2;
                return { ...document, total };
            }
            """;

    @BeforeAll
    static void setUp() throws Exception {
        setUpServer();
        final var admin = client(ADMIN);
        send(admin, new SaveProcedureRequest(TestGlobals.PROJECT, "dbgtrigger", BEFORE_TRIGGER));
        final var trigger = new SaveTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "dbgbefore",
                List.of("CREATED", "UPDATED"), "dbgtrigger");
        trigger.setTiming("BEFORE");
        assertEquals(OperationStatus.OK, send(admin, trigger).getStatus());
    }

    @AfterAll
    static void tearDown() throws Exception {
        SESSIONS.endAll();
        resetConfiguration();
        IocContainer.get(Cache.class).removeTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
        tearDownServer();
    }

    @Test
    public void test_a_before_trigger_paused_past_its_timeout_still_accepts_the_write() throws Exception {
        CONFIGURATION.override(ConfigKey.BEFORE_TRIGGER_TIMEOUT_MS, "300");
        CONFIGURATION.override(ConfigKey.TRIGGERS_ENABLED, "true");
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgtrigger", 2);
        final var writer = client(ADMIN);
        final var save = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var document = new JsonObject();
        document.addProperty("_id", "dbg-1");
        document.addProperty("qty", 2);
        save.setDocument(document);

        final var write = CompletableFuture.supplyAsync(() -> send(writer, save));
        final var stopped = debugger.frames().nextEvent("stopped");
        final var runId = runIdOf(stopped);
        assertEquals("BEFORE_TRIGGER", stopped.get("kind").asJsonString().getValue());
        assertTrue(stopped.get("holdsLocks").asJsonBoolean().getValue());
        Thread.sleep(700);
        control(debugger, sessionId, runId, "CONTINUE");

        assertEquals(OperationStatus.OK, write.get(15, TimeUnit.SECONDS).getStatus());
    }
}
