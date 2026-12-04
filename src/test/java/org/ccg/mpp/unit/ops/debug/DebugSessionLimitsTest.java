package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.DebugAttachRequest;
import org.ccg.mpp.ops.req.DebugControlRequest;
import org.ccg.mpp.ops.req.DebugDetachRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.resp.CallProcedureResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugSessionLimitsTest {
    @BeforeAll
    static void setUp() throws Exception {
        setUpServer();
    }

    @AfterAll
    static void tearDown() throws Exception {
        tearDownServer();
    }

    @AfterEach
    void endSessions() {
        SESSIONS.endAll();
        resetConfiguration();
    }

    private static double resultOf(OperationResponse response) {
        assertInstanceOf(CallProcedureResponse.class, response, response.getMessage());
        return ((CallProcedureResponse) response).getResult().asJsonNumber().getValue().doubleValue();
    }

    private static DebugStackTraceRequest stack(String sessionId, String runId) {
        final var request = new DebugStackTraceRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        return request;
    }

    @Test
    public void test_a_disabled_debugger_refuses_every_operation() {
        CONFIGURATION.override(ConfigKey.SCRIPT_DEBUG_ENABLED, "false");

        final var refused = send(client(ADMIN), new DebugAttachRequest(TestGlobals.PROJECT));

        assertEquals(ErrorCode.DEBUGGING_DISABLED.getCode(), refused.getErrorCode());
    }

    @Test
    public void test_disabled_scripts_refuse_debugging_too() {
        CONFIGURATION.override(ConfigKey.SCRIPTS_ENABLED, "false");

        final var refused = send(client(ADMIN), new DebugAttachRequest(TestGlobals.PROJECT));

        assertEquals(ErrorCode.SCRIPTS_DISABLED.getCode(), refused.getErrorCode());
    }

    @Test
    public void test_an_unknown_project_is_refused() {
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                send(client(ADMIN), new DebugAttachRequest("nosuchproject")).getErrorCode());
    }

    @Test
    public void test_the_session_limit_refuses_one_more() {
        CONFIGURATION.override(ConfigKey.SCRIPT_DEBUG_MAX_SESSIONS, "1");
        attach(client(ADMIN));

        final var refused = send(client(ADMIN), new DebugAttachRequest(TestGlobals.PROJECT));

        assertEquals(ErrorCode.DEBUG_SESSION_LIMIT.getCode(), refused.getErrorCode());
        assertTrue(ErrorCode.DEBUG_SESSION_LIMIT.isRetryable());
    }

    @Test
    public void test_a_session_belongs_to_the_connection_that_attached_it() {
        final var sessionId = attach(client(ADMIN));
        final var detach = new DebugDetachRequest();
        detach.setSessionId(sessionId);

        assertEquals(ErrorCode.DEBUG_SESSION_NOT_FOUND.getCode(), send(client(ADMIN), detach).getErrorCode());
    }

    @Test
    public void test_a_run_that_is_not_paused_is_refused() {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var runId = UUID.randomUUID().toString();

        assertEquals(ErrorCode.DEBUG_RUN_NOT_PAUSED.getCode(), send(debugger, stack(sessionId, runId)).getErrorCode());
        assertEquals(ErrorCode.DEBUG_RUN_NOT_PAUSED.getCode(),
                control(debugger, sessionId, runId, "CONTINUE").getErrorCode());
        assertEquals(ErrorCode.DEBUG_RUN_NOT_PAUSED.getCode(),
                control(debugger, sessionId, runId, DebugControlRequest.PAUSE).getErrorCode());
    }

    @Test
    public void test_a_long_pause_releases_the_run() throws Exception {
        CONFIGURATION.override(ConfigKey.SCRIPT_DEBUG_MAX_PAUSE_MS, "1000");
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 4);

        final var call = callInBackground(ADMIN, "dbgmain", 1);
        runIdOf(debugger.frames().nextEvent("stopped"));
        final var released = debugger.frames().nextEvent("released");

        assertEquals("pauseLimit", released.get("reason").asJsonString().getValue());
        assertEquals(3d, resultOf(call.get(15, TimeUnit.SECONDS)));
    }

    @Test
    public void test_detaching_resumes_a_paused_run() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 4);
        final var call = callInBackground(ADMIN, "dbgmain", 2);
        runIdOf(debugger.frames().nextEvent("stopped"));

        final var detach = new DebugDetachRequest();
        detach.setSessionId(sessionId);
        send(debugger, detach);

        assertEquals(5d, resultOf(call.get(15, TimeUnit.SECONDS)));
    }

    @Test
    public void test_a_departing_connection_resumes_its_paused_runs() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 4);
        final var call = callInBackground(ADMIN, "dbgmain", 3);
        runIdOf(debugger.frames().nextEvent("stopped"));

        SESSIONS.endAllForClient(debugger.id());

        assertEquals(7d, resultOf(call.get(15, TimeUnit.SECONDS)));
    }

    @Test
    public void test_shutdown_pushes_session_ended_and_resumes() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 4);
        final var call = callInBackground(ADMIN, "dbgmain", 4);
        runIdOf(debugger.frames().nextEvent("stopped"));

        SESSIONS.endAll();

        final var ended = debugger.frames().next(frame -> frame.has("errorCode") && !frame.get("errorCode").isJsonNull()
                && "410-2".equals(frame.get("errorCode").asJsonString().getValue()));
        assertNotNull(ended);
        assertEquals(sessionId, ended.get("sessionId").asJsonString().getValue());
        assertEquals(9d, resultOf(call.get(15, TimeUnit.SECONDS)));
    }

    @Test
    public void test_cancelling_a_paused_run_answers_408_2() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 4);
        final var call = callInBackground(ADMIN, "dbgmain", 4);
        final var runId = runIdOf(debugger.frames().nextEvent("stopped"));

        assertTrue(REGISTRY.cancel(runId));

        assertEquals(ErrorCode.SCRIPT_CANCELLED.getCode(), call.get(15, TimeUnit.SECONDS).getErrorCode());
        final var ended = debugger.frames().nextEvent("ended");
        assertEquals("cancelled", ended.get("outcome").asJsonString().getValue());
    }

    @Test
    public void test_the_paused_run_cap_lets_extra_runs_through() throws Exception {
        CONFIGURATION.override(ConfigKey.SCRIPT_DEBUG_MAX_PAUSED_RUNS_PER_SESSION, "1");
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 4);
        final var first = callInBackground(ADMIN, "dbgmain", 1);
        final var runId = runIdOf(debugger.frames().nextEvent("stopped"));

        final var second = callInBackground(ADMIN, "dbgmain", 10);

        assertEquals(21d, resultOf(second.get(15, TimeUnit.SECONDS)));
        assertEquals(OperationStatus.OK, control(debugger, sessionId, runId, "CONTINUE").getStatus());
        assertEquals(3d, resultOf(first.get(15, TimeUnit.SECONDS)));
    }

    @Test
    public void test_release_runs_to_the_end_without_pausing_again() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbglib", 2);
        final var call = callInBackground(ADMIN, "dbgmain", 6);
        final var runId = runIdOf(debugger.frames().nextEvent("stopped"));

        assertEquals(OperationStatus.OK, control(debugger, sessionId, runId, "RELEASE").getStatus());

        final var released = debugger.frames().nextEvent("released");
        assertEquals("detached", released.get("reason").asJsonString().getValue());
        assertEquals(13d, resultOf(call.get(15, TimeUnit.SECONDS)));
    }
}
