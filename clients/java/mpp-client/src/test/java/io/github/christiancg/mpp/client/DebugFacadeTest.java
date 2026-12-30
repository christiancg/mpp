package io.github.christiancg.mpp.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.debug.Breakpoint;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.DebugRunKind;
import io.github.christiancg.mpp.client.debug.DebugSession;
import io.github.christiancg.mpp.client.debug.PlacedBreakpoint;
import io.github.christiancg.mpp.client.debug.VariablesFilter;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.testsupport.FakeServer;
import io.github.christiancg.mpp.testsupport.ProtocolFixtures;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

public class DebugFacadeTest {
    private static final String RUN_ID = "r-1";
    private static final String HASH = "5a1bbe35a7b00cb3fafe71f3dbbbf5ca94feaa31a2e4beaa2b0b4667bf0d9b8f";
    private static final String SCRIPT_REPLY = "ok.debug_set_script_breakpoints";
    private final Recorder recorder = new Recorder();
    private DebugSession session;

    @BeforeEach
    public void replyWithFixtures() {
        final Map<String, ObjectNode> byType = new HashMap<>();
        ProtocolFixtures.responses().stream().filter(fixture -> fixture.name().startsWith("ok.debug_"))
                .forEach(fixture -> {
                    final var frame = (ObjectNode) fixture.body().get("frame");
                    byType.put(fixture.name().equals(SCRIPT_REPLY) ? SCRIPT_REPLY : frame.get("type").asString(),
                            frame);
                });
        recorder.channel.replyWith(request -> byType
                .get(request.has("script") ? SCRIPT_REPLY : request.get("type").asString()).deepCopy());
        session = recorder.shop.debug(DebugOptions.builder().kinds(DebugRunKind.ENTRYPOINT).build(), event -> {
        });
    }

    @Test
    public void test_attach_and_configure_decode_the_session_and_its_nodes() {
        assertEquals(WireFixtureDebugCases.SESSION_ID, session.id());
        assertEquals(List.of("10.0.0.1:9989", "10.0.0.2:9989"), session.nodes());
        assertTrue(session.isActive());
        assertEquals(List.of("local"), session.configure(DebugOptions.defaults()));
        assertFalse(recorder.channel.last().has("kinds"));
        assertFalse(recorder.channel.last().has("pauseOnThrow"));
    }

    @Test
    public void test_set_breakpoints_decodes_each_placement() {
        final var placed = session.setBreakpoints("getOrder", List.of(Breakpoint.at(12), Breakpoint.at(99)));
        assertEquals("getOrder", placed.procedureName());
        assertEquals(3, placed.version());
        assertTrue(placed.procedureExists());
        assertEquals(Optional.of(HASH), placed.sourceHash());
        assertEquals(List.of("local"), placed.nodes());
        assertEquals(2, placed.breakpoints().size());
        final var first = placed.breakpoints().get(0);
        assertEquals(1, first.id());
        assertEquals(12, first.line());
        assertTrue(first.verified());
        assertTrue(first.message().isEmpty());
        final var second = placed.breakpoints().get(1);
        assertFalse(second.verified());
        assertEquals("No statement at or after line 99", second.message().orElseThrow());
    }

    @Test
    public void test_clear_breakpoints_sends_an_empty_set_and_returns_the_placement() {
        final var cleared = session.clearBreakpoints("getOrder");
        assertEquals("getOrder", cleared.procedureName());
        assertTrue(recorder.channel.last().get("breakpoints").isEmpty());
    }

    @Test
    public void test_set_script_breakpoints_sends_the_source_and_decodes_its_hash() {
        final var placed = session.setScriptBreakpoints("return 1;", List.of(Breakpoint.at(2), Breakpoint.at(3)));
        assertEquals("return 1;", recorder.channel.last().get("script").asString());
        assertFalse(recorder.channel.last().has("procedureName"));
        assertTrue(placed.sourceHash().startsWith("c41d0f2b"));
        assertEquals(List.of("local"), placed.nodes());
        assertEquals(List.of(2, 3), placed.breakpoints().stream().map(PlacedBreakpoint::line).toList());
    }

    @Test
    public void test_stack_scopes_variables_evaluate_and_source_decode() {
        final var trace = session.stackTrace(RUN_ID);
        assertEquals(0, recorder.channel.last().get("startFrame").asInt());
        assertEquals(0, recorder.channel.last().get("levels").asInt());
        assertEquals(2, trace.totalFrames());
        assertEquals("total", trace.frames().get(0).name());
        assertEquals("procedures/pricing", trace.frames().get(0).module());
        assertEquals(4, trace.frames().get(0).line());
        assertEquals(5, trace.frames().get(0).column());
        assertEquals(Optional.of(HASH), trace.frames().get(0).sourceHash());
        assertTrue(trace.frames().get(1).sourceHash().isEmpty());
        final var scopes = session.scopes(RUN_ID, 0);
        assertEquals("Local", scopes.get(0).name());
        assertEquals(1, scopes.get(0).variablesReference());
        assertFalse(scopes.get(0).expensive());
        final var variables = session.variables(RUN_ID, 1, VariablesFilter.NAMED, 0, 10);
        assertEquals("named", recorder.channel.last().get("filter").asString());
        assertEquals("lines", variables.get(1).name());
        assertEquals("Array(2)", variables.get(1).value());
        assertEquals("Array", variables.get(1).type());
        assertEquals(4, variables.get(1).variablesReference());
        assertEquals(0, variables.get(1).namedVariables());
        assertEquals(2, variables.get(1).indexedVariables());
        final var value = session.evaluate(RUN_ID, 0, "order.total * 2");
        assertEquals("42", value.value());
        assertEquals("number", value.valueType());
        assertEquals(0, value.variablesReference());
        assertEquals(0, value.indexedVariables());
        final var source = session.source(RUN_ID, "procedures/pricing");
        assertEquals("procedures/pricing", source.module());
        assertTrue(source.source().startsWith("export function total"));
        assertEquals(Optional.of(HASH), source.sourceHash());
    }

    @Test
    public void test_detach_is_sent_once_and_ends_the_session() {
        session.detach();
        session.close();
        assertEquals(1, recorder.channel.requests().stream()
                .filter(request -> "DEBUG_DETACH".equals(request.get("type").asString())).count());
        assertFalse(session.isActive());
    }

    @Test
    public void test_a_refusal_surfaces_as_a_typed_error() {
        recorder.channel.replyWith(request -> FakeServer.error(request, "ERROR", "409-25"));
        final var error = assertThrows(MppException.class, () -> session.scopes(RUN_ID, 0));
        assertTrue(error.hasCode(ErrorCode.DEBUG_RUN_NOT_PAUSED));
    }

    @Test
    public void test_breakpoints_and_options_validate_their_input() {
        assertThrows(IllegalArgumentException.class, () -> Breakpoint.at(0));
        assertThrows(NullPointerException.class, () -> new Breakpoint(1, null, Optional.empty(), Optional.empty()));
        assertThrows(NullPointerException.class, () -> new Breakpoint(1, Optional.empty(), null, Optional.empty()));
        assertThrows(NullPointerException.class, () -> new Breakpoint(1, Optional.empty(), Optional.empty(), null));
        assertThrows(NullPointerException.class, () -> DebugOptions.builder().kinds((DebugRunKind) null));
        final var options = DebugOptions.builder()
                .kinds(DebugRunKind.TRIGGER, DebugRunKind.RUN_SCRIPT, DebugRunKind.TRIGGER).pauseOnThrow(true).build();
        assertEquals(List.of(DebugRunKind.TRIGGER, DebugRunKind.RUN_SCRIPT), options.kinds());
        assertEquals(Optional.of(true), options.pauseOnThrow());
        assertTrue(DebugOptions.defaults().kinds().isEmpty());
        assertTrue(DebugOptions.defaults().pauseOnThrow().isEmpty());
    }
}
