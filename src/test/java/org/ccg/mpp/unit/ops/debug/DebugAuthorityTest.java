package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.req.DebugAttachRequest;
import org.ccg.mpp.ops.req.DebugBreakpointSpec;
import org.ccg.mpp.ops.req.DebugConfigureRequest;
import org.ccg.mpp.ops.req.DebugControlRequest;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.req.RunScriptRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.CallProcedureResponse;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugAuthorityTest {
    private static final String SPIN = "let n = 0;\nwhile (n >= 0) {\n    n++;\n}\nreturn n;\n";
    private static final String THROWER = "const value = 1;\nthrow new TypeError('bad value ' + value);\n";

    @BeforeAll
    static void setUp() throws Exception {
        setUpServer();
        final var admin = client(ADMIN);
        send(admin, new SaveProcedureRequest(TestGlobals.PROJECT, "dbgspin", SPIN));
        send(admin, new SaveProcedureRequest(TestGlobals.PROJECT, "dbgthrow", THROWER));
    }

    @AfterAll
    static void tearDown() throws Exception {
        tearDownServer();
    }

    @AfterEach
    void endSessions() throws Exception {
        SESSIONS.endAll();
        resetConfiguration();
        saveUser(DEVELOPER, false, ScriptPermissionLevel.MANAGE);
        REGISTRY.list().forEach(run -> REGISTRY.cancel(run.runId()));
    }

    private static AdminUserEntry user(ScriptPermissionLevel level) {
        return new AdminUserEntry("someone", "hash", false, new HashSet<>(),
                new HashMap<>(Map.of(TestGlobals.PROJECT, PermissionLevel.READ_WRITE)), new HashMap<>(),
                new HashMap<>(Map.of(TestGlobals.PROJECT, level)));
    }

    @Test
    public void test_attaching_needs_script_manage() {
        final var attach = new DebugAttachRequest(TestGlobals.PROJECT);

        assertTrue(AuthorizationChecker.check(attach, user(ScriptPermissionLevel.MANAGE)).isAllowed());
        assertFalse(AuthorizationChecker.check(attach, user(ScriptPermissionLevel.RUN)).isAllowed());
        assertTrue(
                AuthorizationChecker.check(new DebugStackTraceRequest(), user(ScriptPermissionLevel.NONE)).isAllowed());
    }

    @Test
    public void test_a_manage_user_never_pauses_another_users_run() throws Exception {
        final var debugger = client(DEVELOPER);
        final var sessionId = attach(debugger);
        breakAt(debugger, sessionId, "dbgmain", 4);

        final var adminRun = callInBackground(ADMIN, "dbgmain", 2).get(15, TimeUnit.SECONDS);
        assertEquals(5d, ((CallProcedureResponse) adminRun).getResult().asJsonNumber().getValue().doubleValue());
        assertNull(debugger.frames().pollBriefly());

        final var ownRun = callInBackground(DEVELOPER, "dbgmain", 2);
        final var runId = runIdOf(debugger.frames().nextEvent("stopped"));
        assertEquals(OperationStatus.OK, control(debugger, sessionId, runId, "CONTINUE").getStatus());
        assertEquals(OperationStatus.OK, ownRun.get(15, TimeUnit.SECONDS).getStatus());
    }

    @Test
    public void test_a_revoked_grant_is_refused_on_the_next_request() throws Exception {
        final var debugger = client(DEVELOPER);
        final var sessionId = attach(debugger);
        saveUser(DEVELOPER, false, ScriptPermissionLevel.RUN);
        final var configure = new DebugConfigureRequest();
        configure.setSessionId(sessionId);

        assertEquals(ErrorCode.NO_PERMISSIONS.getCode(), send(debugger, configure).getErrorCode());
    }

    @Test
    public void test_a_session_wide_pause_takes_over_a_run_already_going() throws Exception {
        final var call = callInBackground(ADMIN, "dbgspin", 0);
        assertTrue(awaitRunning());
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var pause = new DebugControlRequest();
        pause.setSessionId(sessionId);
        pause.setAction(DebugControlRequest.PAUSE);

        assertEquals(OperationStatus.OK, send(debugger, pause).getStatus());
        final var stopped = debugger.frames().nextEvent("stopped");
        final var runId = runIdOf(stopped);
        assertEquals("pause", stopped.get("reason").asJsonString().getValue());

        assertTrue(REGISTRY.cancel(runId));
        assertEquals(ErrorCode.SCRIPT_CANCELLED.getCode(), call.get(15, TimeUnit.SECONDS).getErrorCode());
    }

    @Test
    public void test_pause_on_throw_reports_the_error() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var configure = new DebugConfigureRequest();
        configure.setSessionId(sessionId);
        configure.setPauseOnThrow(true);
        send(debugger, configure);

        final var call = callInBackground(ADMIN, "dbgthrow", 0);
        final var stopped = debugger.frames().nextEvent("stopped");
        final var runId = runIdOf(stopped);

        assertEquals("exception", stopped.get("reason").asJsonString().getValue());
        assertEquals("TypeError", stopped.get("exceptionName").asJsonString().getValue());
        assertEquals("bad value 1", stopped.get("exceptionMessage").asJsonString().getValue());
        control(debugger, sessionId, runId, "CONTINUE");
        assertEquals(ErrorCode.SCRIPT_FAILED.getCode(), call.get(15, TimeUnit.SECONDS).getErrorCode());
        assertEquals("error", debugger.frames().nextEvent("ended").get("outcome").asJsonString().getValue());
    }

    @Test
    public void test_a_debugger_statement_pauses_an_ad_hoc_script() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var caller = client(ADMIN);
        final var script = new RunScriptRequest(TestGlobals.PROJECT,
                "const a = 2;\ndebugger;\nconsole.log('after ' + a);\nreturn a;", null);

        final var run = CompletableFuture.supplyAsync(() -> send(caller, script));
        final var stopped = debugger.frames().nextEvent("stopped");
        final var runId = runIdOf(stopped);
        assertEquals("debugger", stopped.get("reason").asJsonString().getValue());
        assertEquals("RUN_SCRIPT", stopped.get("kind").asJsonString().getValue());
        control(debugger, sessionId, runId, "CONTINUE");

        assertEquals(OperationStatus.OK, run.get(15, TimeUnit.SECONDS).getStatus());
        final JsonObject output = debugger.frames().nextEvent("output");
        assertEquals("console", output.get("category").asJsonString().getValue());
        assertEquals("after 2", output.get("text").asJsonString().getValue());
    }

    @Test
    public void test_a_logpoint_reports_without_pausing() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var request = new DebugSetBreakpointsRequest();
        request.setSessionId(sessionId);
        request.setProcedureName("dbgmain");
        request.setBreakpoints(List.of(new DebugBreakpointSpec(4, "start > 1", "1", "start is {start}")));
        send(debugger, request);

        final var call = callInBackground(ADMIN, "dbgmain", 3).get(15, TimeUnit.SECONDS);
        final var output = debugger.frames().nextEvent("output");

        assertEquals(OperationStatus.OK, call.getStatus());
        assertEquals("logpoint", output.get("category").asJsonString().getValue());
        assertEquals("start is 3", output.get("text").asJsonString().getValue());
    }

    @SuppressWarnings("BusyWait")
    private static boolean awaitRunning() throws InterruptedException {
        final var deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            if (!REGISTRY.list().isEmpty()) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }
}
