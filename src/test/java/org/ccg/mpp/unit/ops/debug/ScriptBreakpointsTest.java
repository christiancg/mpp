package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cluster.msg.DebugBreakpointEntry;
import org.ccg.mpp.cluster.msg.DebugSessionDescriptor;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.DebugBreakpointSpec;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.req.DebugSourceRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.req.RunScriptRequest;
import org.ccg.mpp.ops.resp.DebugPlacedBreakpoint;
import org.ccg.mpp.ops.resp.DebugScriptBreakpointsResponse;
import org.ccg.mpp.ops.resp.DebugSourceResponse;
import org.ccg.mpp.ops.resp.DebugStackTraceResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.RunScriptResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.utils.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class ScriptBreakpointsTest {
    private static final String SCRIPT = """
            import args from "args";
            const a = args.n;
            const b = a * 2;

            return b + 1;
            """;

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

    private static OperationResponse breakInScript(Client client, String sessionId, String script, int... lines) {
        final var request = new DebugSetBreakpointsRequest();
        request.setSessionId(sessionId);
        request.setScript(script);
        final var specs = new ArrayList<DebugBreakpointSpec>();
        for (final var line : lines) {
            specs.add(new DebugBreakpointSpec(line, null, null, null));
        }
        request.setBreakpoints(specs);
        return send(client, request);
    }

    private static CompletableFuture<OperationResponse> runInBackground(String script, int n) {
        final var runner = client(ADMIN);
        final var args = new JsonObject();
        args.addProperty("n", n);
        return CompletableFuture
                .supplyAsync(() -> send(runner, new RunScriptRequest(TestGlobals.PROJECT, script, args)));
    }

    private static double resultOf(CompletableFuture<OperationResponse> run) throws Exception {
        final var answer = run.get(15, TimeUnit.SECONDS);
        assertInstanceOf(RunScriptResponse.class, answer, answer.getMessage());
        return ((RunScriptResponse) answer).getResult().asJsonNumber().getValue().doubleValue();
    }

    private static DebugStackTraceRequest stack(String sessionId, String runId) {
        final var request = new DebugStackTraceRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        return request;
    }

    private static DebugSourceRequest source(String sessionId, String runId) {
        final var request = new DebugSourceRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        request.setModule("main");
        return request;
    }

    @SuppressWarnings("BusyWait")
    private static void awaitPausedRun() throws InterruptedException {
        final var deadline = System.currentTimeMillis() + 15_000;
        while (SESSIONS.pausedRunCount() == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
    }

    @Test
    public void test_lines_are_verified_against_the_given_source() {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);

        final var placed = (DebugScriptBreakpointsResponse) breakInScript(debugger, sessionId, SCRIPT, 3, 4, 99);

        assertEquals(JsonUtils.sha256(SCRIPT), placed.getSourceHash());
        assertEquals(List.of(true, true, false),
                placed.getBreakpoints().stream().map(DebugPlacedBreakpoint::isVerified).toList());
        assertEquals(List.of(3, 5, 99), placed.getBreakpoints().stream().map(DebugPlacedBreakpoint::getLine).toList());
        assertEquals("No statement at or after line 99", placed.getBreakpoints().get(2).getMessage());
        assertEquals(List.of("local"), placed.getNodeIds());
    }

    @Test
    public void test_a_script_that_does_not_parse_leaves_every_breakpoint_unverified() {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);

        final var placed = (DebugScriptBreakpointsResponse) breakInScript(debugger, sessionId, "const = ;\nreturn 1;",
                1, 2);

        assertEquals(JsonUtils.sha256("const = ;\nreturn 1;"), placed.getSourceHash());
        for (final var breakpoint : placed.getBreakpoints()) {
            assertFalse(breakpoint.isVerified());
            assertTrue(breakpoint.getMessage().startsWith("The script does not parse: "), breakpoint.getMessage());
        }
    }

    @Test
    public void test_a_run_of_the_same_source_pauses_and_frames_answer_main_with_its_hash() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakInScript(debugger, sessionId, SCRIPT, 3);

        final var run = runInBackground(SCRIPT, 5);
        final var stopped = debugger.frames().nextEvent("stopped");
        final var runId = runIdOf(stopped);
        assertEquals("main", stopped.get("module").asJsonString().getValue());
        assertEquals("RUN_SCRIPT", stopped.get("kind").asJsonString().getValue());
        assertEquals(3, stopped.get("line").asJsonNumber().getValue().intValue());

        final var frame = ((DebugStackTraceResponse) send(debugger, stack(sessionId, runId))).getFrames().getFirst();
        assertEquals("main", frame.getModule());
        assertEquals(JsonUtils.sha256(SCRIPT), frame.getSourceHash());
        final var source = (DebugSourceResponse) send(debugger, source(sessionId, runId));
        assertEquals(SCRIPT, source.getSource());
        assertEquals(JsonUtils.sha256(SCRIPT), source.getSourceHash());

        assertEquals(OperationStatus.OK, control(debugger, sessionId, runId, "CONTINUE").getStatus());
        assertEquals(11d, resultOf(run));
    }

    @Test
    public void test_a_run_of_another_source_does_not_pause() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakInScript(debugger, sessionId, SCRIPT, 3);

        assertEquals(7d, resultOf(runInBackground(SCRIPT + "\n", 3)));
        assertNull(debugger.frames().pollBriefly());
    }

    @Test
    public void test_an_empty_list_removes_the_script_breakpoints() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        breakInScript(debugger, sessionId, SCRIPT, 3);

        final var cleared = (DebugScriptBreakpointsResponse) breakInScript(debugger, sessionId, SCRIPT);

        assertTrue(cleared.getBreakpoints().isEmpty());
        assertEquals(9d, resultOf(runInBackground(SCRIPT, 4)));
        assertNull(debugger.frames().pollBriefly());
    }

    @Test
    public void test_a_session_holds_breakpoints_in_at_most_the_script_cap() {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        for (var i = 0; i < Globals.DEBUG_MAX_SCRIPT_SOURCES; i++) {
            assertEquals(OperationStatus.OK, breakInScript(debugger, sessionId, "return " + i + ";", 1).getStatus());
        }

        final var refused = breakInScript(debugger, sessionId, "return -1;", 1);

        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), refused.getErrorCode());
        assertTrue(refused.getMessage().contains(String.valueOf(Globals.DEBUG_MAX_SCRIPT_SOURCES)));
        assertEquals(OperationStatus.OK, breakInScript(debugger, sessionId, "return 0;", 1).getStatus());
        assertEquals(OperationStatus.OK, breakInScript(debugger, sessionId, "return -1;").getStatus());
        assertEquals(OperationStatus.OK, breakInScript(debugger, sessionId, "return 0;").getStatus());
        assertEquals(OperationStatus.OK, breakInScript(debugger, sessionId, "return -1;", 1).getStatus());
    }

    @Test
    public void test_a_script_above_the_source_limit_is_refused() {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var limit = (int) CONFIGURATION.getScriptMaxSourceBytes();

        final var refused = breakInScript(debugger, sessionId, "x".repeat(limit + 1), 1);

        assertEquals(ErrorCode.SCRIPT_TOO_LARGE.getCode(), refused.getErrorCode());
    }

    @Test
    public void test_a_mirrored_session_keys_script_breakpoints_by_the_source_hash() throws Exception {
        final var sessionId = UUID.randomUUID().toString();
        final var module = "script:" + JsonUtils.sha256(SCRIPT);
        assertTrue(SESSIONS.applyMirror(new DebugSessionDescriptor(sessionId, "127.0.0.1:1", ADMIN, TestGlobals.PROJECT,
                List.of(), false, List.of(new DebugBreakpointEntry(module, 1, 3, null, null, null)), 1L, false)));

        final var run = runInBackground(SCRIPT, 2);
        awaitPausedRun();
        assertEquals(1, SESSIONS.pausedRunCount());

        assertTrue(SESSIONS.applyMirror(new DebugSessionDescriptor(sessionId, "127.0.0.1:1", ADMIN, TestGlobals.PROJECT,
                List.of(), false, List.of(), 1L, true)));
        assertEquals(5d, resultOf(run));
    }

    @Test
    public void test_a_mirror_past_the_script_cap_is_refused() {
        final var entries = new ArrayList<DebugBreakpointEntry>();
        for (var i = 0; i <= Globals.DEBUG_MAX_SCRIPT_SOURCES; i++) {
            entries.add(new DebugBreakpointEntry("script:" + JsonUtils.sha256("return " + i + ";"), i + 1, 1, null,
                    null, null));
        }

        assertFalse(SESSIONS.applyMirror(new DebugSessionDescriptor(UUID.randomUUID().toString(), "127.0.0.1:1", ADMIN,
                TestGlobals.PROJECT, List.of(), false, entries, 1L, false)));
        assertTrue(SESSIONS.applyMirror(new DebugSessionDescriptor(UUID.randomUUID().toString(), "127.0.0.1:1", ADMIN,
                TestGlobals.PROJECT, List.of(), false, entries.subList(1, entries.size()), 1L, false)));
    }
}
