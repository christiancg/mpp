package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.TimeUnit;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugHoldsLocksTest {
    private static final String TRANSACTIONAL = """
            import db from "db";
            import args from "args";
            const before = args.n;
            return db.transaction(() => {
                db.save(db.name, "%s", { _id: "dbg-tx", n: before });
                return before;
            });
            """.formatted(TestGlobals.COLL);

    @BeforeAll
    static void setUp() throws Exception {
        setUpServer();
        final var saved = send(client(ADMIN), new SaveProcedureRequest(TestGlobals.PROJECT, "dbgtx", TRANSACTIONAL));
        assertEquals(OperationStatus.OK, saved.getStatus(), saved.getMessage());
    }

    @AfterEach
    void endSessions() {
        SESSIONS.endAll();
        REGISTRY.list().forEach(run -> REGISTRY.cancel(run.runId()));
    }

    @AfterAll
    static void tearDown() throws Exception {
        tearDownServer();
    }

    @Test
    public void test_a_procedure_holds_locks_only_while_its_transaction_has_written() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgtx", 3, 6);
        final var call = callInBackground(ADMIN, "dbgtx", 4);

        final var outside = debugger.frames().nextEvent("stopped");
        final var runId = runIdOf(outside);
        assertEquals(3, outside.get("line").asJsonNumber().getValue().intValue());
        assertFalse(outside.get("holdsLocks").asJsonBoolean().getValue());
        control(debugger, sessionId, runId, "CONTINUE");

        final var inside = debugger.frames().nextEvent("stopped");
        assertEquals(6, inside.get("line").asJsonNumber().getValue().intValue());
        assertTrue(inside.get("holdsLocks").asJsonBoolean().getValue());
        control(debugger, sessionId, runId, "CONTINUE");

        assertEquals(OperationStatus.OK, call.get(15, TimeUnit.SECONDS).getStatus());
    }

    @Test
    public void test_a_procedure_that_opens_no_transaction_holds_no_locks() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 3);
        final var call = callInBackground(ADMIN, "dbgmain", 3);

        final var stopped = debugger.frames().nextEvent("stopped");
        assertFalse(stopped.get("holdsLocks").asJsonBoolean().getValue());
        control(debugger, sessionId, runIdOf(stopped), "CONTINUE");

        assertEquals(OperationStatus.OK, call.get(15, TimeUnit.SECONDS).getStatus());
    }
}
