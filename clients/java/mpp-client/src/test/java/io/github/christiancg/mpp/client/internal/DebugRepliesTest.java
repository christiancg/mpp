package io.github.christiancg.mpp.client.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.debug.DebugContinuedEvent;
import io.github.christiancg.mpp.client.debug.DebugEndedEvent;
import io.github.christiancg.mpp.client.debug.DebugOutputEvent;
import io.github.christiancg.mpp.client.debug.DebugReleasedEvent;
import io.github.christiancg.mpp.client.debug.DebugStoppedEvent;
import io.github.christiancg.mpp.client.debug.DebugUnknownEvent;
import io.github.christiancg.mpp.client.debug.VariablesFilter;
import io.github.christiancg.mpp.testsupport.FakeServer;
import io.github.christiancg.mpp.testsupport.ProtocolFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

public class DebugRepliesTest {
    private static ObjectNode frame(String name) {
        return (ObjectNode) ProtocolFixtures.responses().stream().filter(fixture -> fixture.name().equals(name))
                .findFirst().orElseThrow().body().get("frame");
    }

    @Test
    public void test_a_stopped_event_decodes_every_field() {
        final var stopped = assertInstanceOf(DebugStoppedEvent.class,
                DebugReplies.event(frame("frames.debug_stopped")));
        assertEquals("9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11", stopped.sessionId());
        assertEquals("3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35", stopped.runId());
        assertEquals("local", stopped.node());
        assertEquals("ENTRYPOINT", stopped.kind());
        assertEquals("getOrder", stopped.procedureName());
        assertEquals("breakpoint", stopped.reason());
        assertEquals(List.of(1), stopped.breakpointIds());
        assertEquals("procedures/getOrder", stopped.module());
        assertEquals(12, stopped.line());
        assertEquals(5, stopped.column());
        assertTrue(stopped.exceptionName().isEmpty());
        assertTrue(stopped.conditionError().isEmpty());
        final var thrown = assertInstanceOf(DebugStoppedEvent.class,
                DebugReplies.event(frame("frames.debug_stopped_exception")));
        assertTrue(thrown.holdsLocks());
        assertEquals("TypeError", thrown.exceptionName().orElseThrow());
        assertTrue(thrown.exceptionMessage().orElseThrow().startsWith("Cannot read"));
    }

    @Test
    public void test_the_other_events_decode_to_their_types() {
        assertInstanceOf(DebugContinuedEvent.class, DebugReplies.event(frame("frames.debug_continued")));
        final var output = assertInstanceOf(DebugOutputEvent.class, DebugReplies.event(frame("frames.debug_output")));
        assertEquals("logpoint", output.category());
        assertEquals("total is 42", output.text());
        assertEquals("OK",
                assertInstanceOf(DebugEndedEvent.class, DebugReplies.event(frame("frames.debug_ended"))).outcome());
        assertEquals("pauseLimit",
                assertInstanceOf(DebugReleasedEvent.class, DebugReplies.event(frame("frames.debug_released")))
                        .reason());
    }

    @Test
    public void test_an_unknown_event_keeps_its_frame_and_missing_fields_default() {
        final var frame = FakeServer.MAPPER.createObjectNode().put("type", "DEBUG_ATTACH").put("isEvent", true)
                .put("event", "rewound").put("depth", 3);
        final var unknown = assertInstanceOf(DebugUnknownEvent.class, DebugReplies.event(frame));
        assertEquals("rewound", unknown.event());
        assertEquals("", unknown.runId());
        assertEquals(3, unknown.frame().getLong("depth").orElseThrow());
        final var bare = FakeServer.MAPPER.createObjectNode().put("event", "stopped");
        final var stopped = assertInstanceOf(DebugStoppedEvent.class, DebugReplies.event(bare));
        assertTrue(stopped.breakpointIds().isEmpty());
        assertEquals(-1, DebugReplies.breakpoints(bare).version());
        assertFalse(DebugReplies.breakpoints(bare).procedureExists());
        assertEquals(0, DebugReplies.stackTrace(bare).totalFrames());
        assertTrue(DebugReplies.scopes(bare).isEmpty());
        assertTrue(DebugReplies.variables(bare).isEmpty());
        assertEquals("indexed", VariablesFilter.INDEXED.wireName());
    }
}
