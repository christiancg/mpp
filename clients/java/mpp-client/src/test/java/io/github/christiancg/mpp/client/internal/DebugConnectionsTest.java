package io.github.christiancg.mpp.client.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.debug.DebugAction;
import io.github.christiancg.mpp.client.debug.DebugContinuedEvent;
import io.github.christiancg.mpp.client.debug.DebugEvent;
import io.github.christiancg.mpp.client.debug.DebugHandler;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.DebugStoppedEvent;
import io.github.christiancg.mpp.client.error.ConnectionLostException;
import io.github.christiancg.mpp.client.error.DebugSessionEndedException;
import io.github.christiancg.mpp.client.error.ForbiddenException;
import io.github.christiancg.mpp.testsupport.FakeServer;
import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

public class DebugConnectionsTest {
    private static final String SESSION = "s-1";
    private static final String STOPPED = "{\"type\":\"DEBUG_ATTACH\",\"status\":\"OK\",\"message\":\"Debug event\","
            + "\"errorCode\":null,\"sessionId\":\"s-1\",\"isEvent\":true,\"event\":\"stopped\",\"runId\":\"r-1\","
            + "\"node\":\"local\",\"kind\":\"CALL_PROCEDURE\",\"procedureName\":\"target\",\"reason\":\"breakpoint\","
            + "\"breakpointIds\":[1],\"module\":\"procedures/target\",\"line\":4,\"column\":1,\"holdsLocks\":false}\n";
    private static final String CONTINUED = "{\"type\":\"DEBUG_ATTACH\",\"status\":\"OK\",\"sessionId\":\"s-1\","
            + "\"isEvent\":true,\"event\":\"continued\",\"runId\":\"r-1\"}\n";
    private static final String ENDED = "{\"type\":\"DEBUG_ATTACH\",\"status\":\"NOT_FOUND\",\"message\":"
            + "\"The debug session ended\",\"errorCode\":\"410-2\",\"sessionId\":\"s-1\"}\n";

    private static final class Recorded implements DebugHandler {
        final BlockingQueue<Object> events = new LinkedBlockingQueue<>();
        volatile boolean throwOnEvent;

        @Override
        public void onEvent(DebugEvent event) {
            events.add(event);
            if (throwOnEvent) {
                throw new IllegalStateException("handler failed");
            }
        }

        @Override
        public void onEnded(DebugSessionEndedException reason) {
            events.add(reason);
        }

        @Override
        public void onError(Throwable error) {
            events.add(error);
        }

        Object next() throws InterruptedException {
            final var event = events.poll(5, TimeUnit.SECONDS);
            if (event == null) {
                throw new AssertionError("no debug event within 5 s");
            }
            return event;
        }
    }

    private static FakeServer debugServer(boolean pushAfterAttach) throws IOException {
        return new FakeServer((request, session) -> {
            final var reply = FakeServer.ok(request);
            if ("DEBUG_ATTACH".equals(request.get("type").asString())) {
                reply.put("sessionId", SESSION).putArray("nodeIds").add("local");
                session.send(reply);
                if (pushAfterAttach) {
                    session.sendRaw(STOPPED);
                }
                return;
            }
            session.send(reply);
        });
    }

    private static DebugConnections debuggers(FakeServer server) {
        final var settings = Wire.settings(server).build();
        return new DebugConnections(Wire.factory(settings), settings.requestTimeout());
    }

    @Test
    public void test_a_session_gets_its_own_connection_and_its_events_in_order() throws Exception {
        try (var server = debugServer(true); var debuggers = debuggers(server)) {
            final var handler = new Recorded();
            final var session = debuggers.attach("shop", DebugOptions.defaults(), handler);
            assertEquals(SESSION, session.id());
            assertEquals(java.util.List.of("local"), session.nodeIds());
            final var stopped = assertInstanceOf(DebugStoppedEvent.class, handler.next());
            assertEquals("r-1", stopped.runId());
            assertEquals(java.util.List.of(1), stopped.breakpointIds());
            session.control(stopped.runId(), DebugAction.CONTINUE);
            server.awaitSession(0).sendRaw(CONTINUED);
            assertInstanceOf(DebugContinuedEvent.class, handler.next());
            assertEquals(1, debuggers.openConnections());
            assertTrue(session.isActive());
            session.detach();
            session.close();
            assertEquals(SESSION, server.nextRequestOfType("DEBUG_DETACH").get("sessionId").asString());
            assertFalse(session.isActive());
            assertEquals(0, debuggers.openConnections());
            assertNull(handler.events.poll(200, TimeUnit.MILLISECONDS));
        }
    }

    @Test
    public void test_every_session_opens_another_connection() throws Exception {
        try (var server = debugServer(false); var debuggers = debuggers(server)) {
            debuggers.attach("shop", DebugOptions.defaults(), new Recorded());
            debuggers.attach("shop", DebugOptions.defaults(), new Recorded());
            assertEquals(2, server.acceptedConnections());
            assertEquals(2, debuggers.openConnections());
        }
    }

    @Test
    @SuppressWarnings("BusyWait")
    public void test_the_end_frame_calls_on_ended_and_closes_the_connection() throws Exception {
        try (var server = debugServer(false); var debuggers = debuggers(server)) {
            final var handler = new Recorded();
            final var session = debuggers.attach("shop", DebugOptions.defaults(), handler);
            server.awaitSession(0).sendRaw(ENDED);
            final var ended = assertInstanceOf(DebugSessionEndedException.class, handler.next());
            assertEquals("410-2", ended.rawCode().orElseThrow());
            final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (debuggers.openConnections() > 0 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertFalse(session.isActive());
            session.detach();
            assertNull(handler.events.poll(200, TimeUnit.MILLISECONDS));
        }
    }

    @Test
    public void test_a_throwing_handler_reaches_on_error_and_a_lost_connection_is_reported() throws Exception {
        try (var server = debugServer(false); var debuggers = debuggers(server)) {
            final var handler = new Recorded();
            final var session = debuggers.attach("shop", DebugOptions.defaults(), handler);
            handler.throwOnEvent = true;
            server.awaitSession(0).sendRaw(STOPPED);
            assertInstanceOf(DebugStoppedEvent.class, handler.next());
            assertInstanceOf(IllegalStateException.class, handler.next());
            server.awaitSession(0).close();
            assertInstanceOf(ConnectionLostException.class, handler.next());
            assertFalse(session.isActive());
            assertThrows(ConnectionLostException.class, () -> session.stackTrace("r-1"));
        }
    }

    @Test
    public void test_a_refused_attach_closes_its_connection() throws Exception {
        try (var server = new FakeServer((request,
                session) -> session.send("DEBUG_ATTACH".equals(request.get("type").asString())
                        ? FakeServer.error(request, "FORBIDDEN", "403-7")
                        : FakeServer.ok(request)));
                var debuggers = debuggers(server)) {
            final var error = assertThrows(ForbiddenException.class,
                    () -> debuggers.attach("shop", DebugOptions.defaults(), new Recorded()));
            assertEquals("403-7", error.rawCode().orElseThrow());
            assertEquals(0, debuggers.openConnections());
        }
    }

    @Test
    public void test_closing_the_client_side_ends_every_session_quietly() throws Exception {
        try (var server = debugServer(false)) {
            final var handler = new Recorded();
            final var debuggers = debuggers(server);
            final var session = debuggers.attach("shop", DebugOptions.defaults(), handler);
            debuggers.close();
            assertFalse(session.isActive());
            assertEquals(0, debuggers.openConnections());
            assertNull(handler.events.poll(200, TimeUnit.MILLISECONDS));
        }
    }
}
