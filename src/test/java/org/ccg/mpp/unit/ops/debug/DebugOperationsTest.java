package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.debug.DebugOperationHelper;
import org.ccg.mpp.ops.req.DebugConfigureRequest;
import org.ccg.mpp.ops.req.DebugDetachRequest;
import org.ccg.mpp.ops.req.DebugEvaluateRequest;
import org.ccg.mpp.ops.req.DebugScopesRequest;
import org.ccg.mpp.ops.req.DebugSourceRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.req.DebugVariablesRequest;
import org.ccg.mpp.ops.resp.CallProcedureResponse;
import org.ccg.mpp.ops.resp.DebugCoverageResponse;
import org.ccg.mpp.ops.resp.DebugEvaluateResponse;
import org.ccg.mpp.ops.resp.DebugPlacedBreakpoint;
import org.ccg.mpp.ops.resp.DebugScopesResponse;
import org.ccg.mpp.ops.resp.DebugSetBreakpointsResponse;
import org.ccg.mpp.ops.resp.DebugSourceResponse;
import org.ccg.mpp.ops.resp.DebugStackTraceResponse;
import org.ccg.mpp.ops.resp.DebugVariablesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.SharedModuleFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugOperationsTest {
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

    private static DebugStackTraceRequest stack(String sessionId, String runId) {
        final var request = new DebugStackTraceRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        return request;
    }

    private static DebugScopesRequest scopes(String sessionId, String runId) {
        final var request = new DebugScopesRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        return request;
    }

    private static DebugVariablesRequest variables(String sessionId, String runId, int reference) {
        final var request = new DebugVariablesRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        request.setVariablesReference(reference);
        return request;
    }

    private static DebugEvaluateRequest evaluate(String sessionId, String runId, String expression) {
        final var request = new DebugEvaluateRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        request.setExpression(expression);
        return request;
    }

    private static DebugSourceRequest source(String sessionId, String runId, String module) {
        final var request = new DebugSourceRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        request.setModule(module);
        return request;
    }

    @Test
    public void test_a_breakpoint_pauses_a_call_that_answers_every_inspection() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var placed = (DebugSetBreakpointsResponse) breakAt(debugger, sessionId, "dbgmain", 4, 99);
        assertEquals(List.of(true, false),
                placed.getBreakpoints().stream().map(DebugPlacedBreakpoint::isVerified).toList());
        assertEquals(1L, placed.getVersion());

        final var call = callInBackground(ADMIN, "dbgmain", 5);
        final var stopped = debugger.frames().nextEvent("stopped");
        final var runId = runIdOf(stopped);
        assertEquals("procedures/dbgmain", stopped.get("module").asJsonString().getValue());
        assertEquals("CALL_PROCEDURE", stopped.get("kind").asJsonString().getValue());
        assertEquals("dbgmain", stopped.get("procedureName").asJsonString().getValue());

        final var trace = (DebugStackTraceResponse) send(debugger, stack(sessionId, runId));
        assertEquals(1, trace.getTotalFrames());
        assertEquals(4, trace.getFrames().getFirst().getLine());
        assertNotNull(trace.getFrames().getFirst().getSourceHash());

        final var scopeList = (DebugScopesResponse) send(debugger, scopes(sessionId, runId));
        final var module = scopeList.getScopes().getFirst();
        final var listed = (DebugVariablesResponse) send(debugger,
                variables(sessionId, runId, module.getVariablesReference()));
        assertTrue(listed.getVariables().stream()
                .anyMatch(variable -> variable.getName().equals("start") && variable.getValue().equals("5")));

        final var evaluated = (DebugEvaluateResponse) send(debugger, evaluate(sessionId, runId, "start * 10"));
        assertEquals("50", evaluated.getValue());
        final var failed = send(debugger, evaluate(sessionId, runId, "null.boom"));
        assertEquals(ErrorCode.DEBUG_EVALUATION_FAILED.getCode(), failed.getErrorCode());
        assertTrue(failed.getMessage().startsWith("TypeError"), failed.getMessage());

        assertEquals(OperationStatus.OK, control(debugger, sessionId, runId, "STEP_INTO").getStatus());
        final var stepped = debugger.frames().nextEvent("stopped");
        assertEquals("procedures/dbglib", stepped.get("module").asJsonString().getValue());
        assertEquals("step", stepped.get("reason").asJsonString().getValue());
        final var library = (DebugSourceResponse) send(debugger, source(sessionId, runId, "procedures/dbglib"));
        assertEquals(LIBRARY, library.getSource());
        assertEquals(ErrorCode.PROCEDURE_NOT_FOUND.getCode(),
                send(debugger, source(sessionId, runId, "args")).getErrorCode());

        assertEquals(OperationStatus.OK, control(debugger, sessionId, runId, "CONTINUE").getStatus());
        final var answer = (CallProcedureResponse) call.get(15, TimeUnit.SECONDS);
        assertEquals(11d, answer.getResult().asJsonNumber().getValue().doubleValue());
        final JsonObject ended = debugger.frames().nextEvent("ended");
        assertEquals("OK", ended.get("outcome").asJsonString().getValue());
        assertEquals(ErrorCode.DEBUG_RUN_NOT_PAUSED.getCode(), send(debugger, stack(sessionId, runId)).getErrorCode());
    }

    @Test
    public void test_a_paused_run_reads_the_source_of_a_shared_module_its_project_can_import() throws Exception {
        SharedModuleFixtures
                .save(SharedModuleFixtures.sharedWith("dbgshared", "export const one = 1;", TestGlobals.PROJECT));
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry("dbg_other_project"));
        SharedModuleFixtures
                .save(SharedModuleFixtures.sharedWith("dbgforeign", "export const two = 2;", "dbg_other_project"));
        try {
            final var debugger = client(ADMIN);
            final var sessionId = attach(debugger);
            breakAt(debugger, sessionId, "dbgmain", 4);
            final var call = callInBackground(ADMIN, "dbgmain", 1);
            final var runId = runIdOf(debugger.frames().nextEvent("stopped"));

            final var shared = (DebugSourceResponse) send(debugger, source(sessionId, runId, "shared/dbgshared"));
            assertEquals("export const one = 1;", shared.getSource());
            assertEquals(ErrorCode.PROCEDURE_NOT_FOUND.getCode(),
                    send(debugger, source(sessionId, runId, "shared/dbgforeign")).getErrorCode());
            assertEquals(ErrorCode.PROCEDURE_NOT_FOUND.getCode(),
                    send(debugger, source(sessionId, runId, "shared/dbgmissing")).getErrorCode());

            control(debugger, sessionId, runId, "CONTINUE");
            call.get(15, TimeUnit.SECONDS);
        } finally {
            SharedModuleFixtures.clear();
        }
    }

    @Test
    public void test_breakpoints_on_a_missing_procedure_are_unverified() {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);

        final var placed = (DebugSetBreakpointsResponse) breakAt(debugger, sessionId, "nosuchproc", 3);

        assertEquals(-1L, placed.getVersion());
        assertNull(placed.getSourceHash());
        assertFalse(placed.getBreakpoints().getFirst().isVerified());
        assertTrue(placed.getBreakpoints().getFirst().getMessage().contains("nosuchproc"));
    }

    @Test
    public void test_configure_and_detach_answer_ok() {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var configure = new DebugConfigureRequest();
        configure.setSessionId(sessionId);
        configure.setKinds(List.of("TRIGGER"));
        configure.setPauseOnThrow(true);

        final var configured = send(debugger, configure);
        final var detach = new DebugDetachRequest();
        detach.setSessionId(sessionId);
        final OperationResponse detached = send(debugger, detach);

        assertInstanceOf(DebugCoverageResponse.class, configured);
        assertEquals(List.of("local"), ((DebugCoverageResponse) configured).getNodeIds());
        assertEquals(OperationStatus.OK, detached.getStatus());
        assertEquals(ErrorCode.DEBUG_SESSION_NOT_FOUND.getCode(), send(debugger, detach).getErrorCode());
    }

    @Test
    public void test_a_debug_operation_that_breaks_does_not_say_a_script_failed() {
        final var debugger = client(ADMIN);
        final var configure = new DebugConfigureRequest();
        configure.setSessionId(attach(debugger));
        configure.setKinds(List.of("NOPE"));

        final var response = DebugOperationHelper.process(configure, debugger.id(), ADMIN);

        assertEquals(ErrorCode.ERROR_PROCESSING_DEBUG_OPERATION.getCode(), response.getErrorCode());
    }

    @Test
    public void test_a_kinds_filter_lets_other_kinds_run_through() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var configure = new DebugConfigureRequest();
        configure.setSessionId(sessionId);
        configure.setKinds(List.of("SCHEDULE"));
        send(debugger, configure);
        breakAt(debugger, sessionId, "dbgmain", 4);

        final var answer = (CallProcedureResponse) callInBackground(ADMIN, "dbgmain", 2).get(15, TimeUnit.SECONDS);

        assertEquals(5d, answer.getResult().asJsonNumber().getValue().doubleValue());
        assertNull(debugger.frames().pollBriefly());
    }
}
