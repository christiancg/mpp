package org.ccg.mpp.unit.ops.debug;

import static org.ccg.mpp.unit.ops.debug.DebugFixture.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cluster.DebugPeerHandler;
import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.cluster.msg.DebugBreakpointEntry;
import org.ccg.mpp.cluster.msg.DebugSessionDescriptor;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.debug.DebugOperationHelper;
import org.ccg.mpp.ops.req.DebugControlRequest;
import org.ccg.mpp.ops.req.DebugDetachRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.resp.DebugStackTraceResponse;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugMirrorTest {
    private static final String ORIGIN = "127.0.0.1:1";
    private static final EJson EJSON = IocContainer.get(EJson.class);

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

    private static DebugSessionDescriptor descriptor(String sessionId, List<DebugBreakpointEntry> breakpoints,
            List<String> kinds, boolean detached) {
        return new DebugSessionDescriptor(sessionId, ORIGIN, ADMIN, TestGlobals.PROJECT, kinds, false, breakpoints, 1L,
                detached);
    }

    private static List<DebugBreakpointEntry> lineFour() {
        return List.of(new DebugBreakpointEntry("procedures/dbgmain", 1, 4, null, null, null));
    }

    private static DebugStackTraceRequest stack(String sessionId, String runId) {
        final var request = new DebugStackTraceRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        return request;
    }

    private static DebugControlRequest control(String sessionId, String runId, String action) {
        final var request = new DebugControlRequest();
        request.setSessionId(sessionId);
        request.setRunId(runId);
        request.setAction(action);
        return request;
    }

    @SuppressWarnings("BusyWait")
    private static String awaitPausedRun() throws InterruptedException {
        final var deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            if (SESSIONS.pausedRunCount() > 0) {
                return REGISTRY.list().getFirst().runId();
            }
            Thread.sleep(10);
        }
        return null;
    }

    @Test
    public void test_a_mirrored_session_pauses_a_local_run_that_peer_commands_drive() throws Exception {
        final var sessionId = UUID.randomUUID().toString();
        assertTrue(SESSIONS.applyMirror(descriptor(sessionId, lineFour(), List.of(), false)));
        final var call = callInBackground(ADMIN, "dbgmain", 5);
        final var runId = awaitPausedRun();
        assertNotNull(runId);

        final var trace = DebugOperationHelper.processForPeer(stack(sessionId, runId), ADMIN);
        assertEquals(4, ((DebugStackTraceResponse) trace).getFrames().getFirst().getLine());
        assertEquals(ErrorCode.DEBUG_SESSION_NOT_FOUND.getCode(),
                DebugOperationHelper.processForPeer(stack(sessionId, runId), DEVELOPER).getErrorCode());
        final var detach = new DebugDetachRequest();
        detach.setSessionId(sessionId);
        assertEquals(ErrorCode.INVALID_COMMAND.getCode(),
                DebugOperationHelper.processForPeer(detach, ADMIN).getErrorCode());

        assertEquals(OperationStatus.OK,
                DebugOperationHelper.processForPeer(control(sessionId, runId, "CONTINUE"), ADMIN).getStatus());
        assertEquals(OperationStatus.OK, call.get(15, TimeUnit.SECONDS).getStatus());
        assertEquals(OperationStatus.OK, DebugOperationHelper
                .processForPeer(control(sessionId, null, DebugControlRequest.PAUSE), ADMIN).getStatus());
    }

    @Test
    public void test_a_detached_mirror_releases_its_paused_run() throws Exception {
        final var sessionId = UUID.randomUUID().toString();
        SESSIONS.applyMirror(descriptor(sessionId, lineFour(), List.of("CALL_PROCEDURE"), false));
        final var call = callInBackground(ADMIN, "dbgmain", 1);
        assertNotNull(awaitPausedRun());

        assertTrue(SESSIONS.applyMirror(descriptor(sessionId, List.of(), List.of(), true)));

        assertEquals(OperationStatus.OK, call.get(15, TimeUnit.SECONDS).getStatus());
    }

    @Test
    public void test_a_mirror_that_breaks_the_limits_is_refused() {
        final var id = UUID.randomUUID().toString();
        assertFalse(SESSIONS.applyMirror(descriptor(id, List.of(), List.of("NOPE"), false)));
        assertFalse(SESSIONS.applyMirror(descriptor(id,
                List.of(new DebugBreakpointEntry("procedures/x", 1, 0, null, null, null)), List.of(), false)));
        assertFalse(SESSIONS.applyMirror(descriptor(id,
                List.of(new DebugBreakpointEntry("procedures/x", 1, 2, null, "often", null)), List.of(), false)));
        assertFalse(SESSIONS.applyMirror(
                descriptor(id, List.of(new DebugBreakpointEntry("procedures/x", 1, 2, "y".repeat(5000), null, null)),
                        List.of(), false)));
        final var many = new ArrayList<DebugBreakpointEntry>();
        for (var i = 1; i <= 1001; i++) {
            many.add(new DebugBreakpointEntry("procedures/x", i, i, null, null, null));
        }
        assertFalse(SESSIONS.applyMirror(descriptor(id, many, List.of(), false)));
        assertFalse(SESSIONS.applyMirror(new DebugSessionDescriptor(null, ORIGIN, ADMIN, TestGlobals.PROJECT, List.of(),
                false, List.of(), 1L, false)));
        assertFalse(SESSIONS.applyMirror(null));
    }

    @Test
    public void test_events_relayed_from_a_peer_reach_the_client_and_route_commands() throws Exception {
        final var debugger = client(ADMIN);
        final var sessionId = attach(debugger);
        final var remoteRun = UUID.randomUUID().toString();
        final var stopped = "{\"type\":\"DEBUG_ATTACH\",\"status\":\"OK\",\"sessionId\":\"" + sessionId
                + "\",\"isEvent\":true,\"event\":\"stopped\",\"runId\":\"" + remoteRun + "\"}";

        assertTrue(SESSIONS.relayFromPeer(sessionId, stopped, ORIGIN));
        assertFalse(SESSIONS.relayFromPeer(UUID.randomUUID().toString(), stopped, ORIGIN));
        final var pushed = debugger.frames().nextEvent("stopped");
        assertEquals(remoteRun, pushed.get("runId").asJsonString().getValue());

        final var request = stack(sessionId, remoteRun);
        final var forwarded = DebugOperationHelper.forwardIfRemote(request, EJSON.toJson(request), debugger.id(),
                ADMIN);
        assertTrue(forwarded.contains(ErrorCode.DEBUG_RUN_NOT_PAUSED.getCode()), forwarded);
        assertNull(DebugOperationHelper.forwardIfRemote(request, null, debugger.id(), ADMIN));
        assertNull(DebugOperationHelper.forwardIfRemote(stack(sessionId, UUID.randomUUID().toString()), "{}",
                debugger.id(), ADMIN));
        assertNull(DebugOperationHelper.forwardIfRemote(control(sessionId, null, DebugControlRequest.PAUSE), "{}",
                debugger.id(), ADMIN));

        final var ended = stopped.replace("\"stopped\"", "\"ended\"");
        assertTrue(SESSIONS.relayFromPeer(sessionId, ended, ORIGIN));
        assertNull(DebugOperationHelper.forwardIfRemote(request, "{}", debugger.id(), ADMIN));
    }

    @Test
    public void test_the_peer_handler_answers_every_debug_message() {
        final var sync = new ClusterMessage();
        sync.setType(ClusterMessageType.DEBUG_SYNC);
        sync.setDebugSession(descriptor(UUID.randomUUID().toString(), List.of(), List.of(), false));
        assertEquals(ClusterMessageType.DEBUG_SYNC_ACK, DebugPeerHandler.handle(sync).getType());
        sync.setDebugSession(descriptor(UUID.randomUUID().toString(), List.of(), List.of("NOPE"), false));
        assertEquals(ClusterMessageType.ERROR, DebugPeerHandler.handle(sync).getType());

        final var event = new ClusterMessage();
        event.setType(ClusterMessageType.DEBUG_EVENT);
        event.setDebugSessionId(UUID.randomUUID().toString());
        event.setForwardBody("{\"event\":\"output\"}");
        final var eventAck = DebugPeerHandler.handle(event);
        assertEquals(ClusterMessageType.DEBUG_EVENT_ACK, eventAck.getType());
        assertFalse(eventAck.isDebugSessionKnown());

        final var command = new ClusterMessage();
        command.setType(ClusterMessageType.DEBUG_COMMAND);
        command.setActingUser(ADMIN);
        command.setForwardBody(EJSON.toJson(stack(UUID.randomUUID().toString(), UUID.randomUUID().toString())));
        final var commandAck = DebugPeerHandler.handle(command);
        assertEquals(ClusterMessageType.DEBUG_COMMAND_ACK, commandAck.getType());
        assertTrue(commandAck.getForwardBody().contains(ErrorCode.DEBUG_SESSION_NOT_FOUND.getCode()));
        command.setForwardBody("{\"type\":\"DEBUG_STACK_TRACE\",\"sessionId\":\"nope\"}");
        assertTrue(DebugPeerHandler.handle(command).getForwardBody().contains(ErrorCode.INVALID_COMMAND.getCode()));
    }
}
