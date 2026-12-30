package io.github.christiancg.mpp.client.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.christiancg.mpp.client.Document;
import io.github.christiancg.mpp.client.MppClient;
import io.github.christiancg.mpp.client.Project;
import io.github.christiancg.mpp.client.ScriptResult;
import io.github.christiancg.mpp.client.debug.Breakpoint;
import io.github.christiancg.mpp.client.debug.DebugAction;
import io.github.christiancg.mpp.client.debug.DebugContinuedEvent;
import io.github.christiancg.mpp.client.debug.DebugEndedEvent;
import io.github.christiancg.mpp.client.debug.DebugEvent;
import io.github.christiancg.mpp.client.debug.DebugHandler;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.DebugRunKind;
import io.github.christiancg.mpp.client.debug.DebugStoppedEvent;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.scripting.ProcedureDefinition;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugIT extends ServerIT {
    private static final String LIBRARY = """
            export function double(x) {
                const y = x * 2;
                return y;
            }
            """;
    private static final String TARGET = """
            import { double } from "procedures/lib";
            import args from "args";
            const start = args.n;
            const value = double(start);
            return value + 1;
            """;

    private Project project;

    private static final class Events implements DebugHandler {
        final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();

        @Override
        public void onEvent(DebugEvent event) {
            queue.add(event);
        }

        @Override
        public void onError(Throwable error) {
            queue.add(error);
        }

        <T> T next(Class<T> type) throws InterruptedException {
            while (true) {
                final var event = queue.poll(20, TimeUnit.SECONDS);
                if (event == null) {
                    throw new AssertionError("no " + type.getSimpleName() + " within 20 s");
                }
                if (type.isInstance(event)) {
                    return type.cast(event);
                }
                if (event instanceof Throwable error) {
                    throw new AssertionError("the debug session failed", error);
                }
            }
        }
    }

    @BeforeAll
    public void saveProcedures() {
        project = client.project("debug_it");
        project.create();
        project.procedures().save(ProcedureDefinition.builder("lib", LIBRARY).build());
        project.procedures().save(ProcedureDefinition.builder("target", TARGET).build());
    }

    @Test
    public void test_a_breakpoint_pauses_a_call_from_another_client_and_steps_into_the_library() throws Exception {
        final var events = new Events();
        try (var session = project.debug(DebugOptions.builder().kinds(DebugRunKind.CALL_PROCEDURE).build(), events);
                var caller = MppClient.connect(ItSettings.of(server).build())) {
            assertFalse(session.id().isEmpty());
            final var placed = session.setBreakpoints("target", List.of(Breakpoint.at(4)));
            assertTrue(placed.procedureExists());
            assertTrue(placed.breakpoints().get(0).verified());
            final CompletableFuture<ScriptResult> call = CompletableFuture
                    .supplyAsync(() -> caller.project("debug_it").procedures().call("target", Document.of("n", 5)));
            final var stopped = events.next(DebugStoppedEvent.class);
            assertEquals("breakpoint", stopped.reason());
            assertEquals("target", stopped.procedureName());
            assertEquals(4, stopped.line());
            final var runId = stopped.runId();
            final var trace = session.stackTrace(runId);
            assertFalse(trace.frames().isEmpty());
            final var frameId = trace.frames().get(0).id();
            final var scopes = session.scopes(runId, frameId);
            assertFalse(scopes.isEmpty());
            final var variables = session.variables(runId, scopes.get(0).variablesReference());
            assertTrue(variables.stream().anyMatch(variable -> "start".equals(variable.name())), variables::toString);
            assertEquals("50", session.evaluate(runId, frameId, "start * 10").value());
            final var thrown = assertThrows(MppException.class, () -> session.evaluate(runId, frameId, "null.boom"));
            assertTrue(thrown.hasCode(ErrorCode.DEBUG_EVALUATION_FAILED));
            session.control(runId, DebugAction.STEP_INTO);
            events.next(DebugContinuedEvent.class);
            final var inside = events.next(DebugStoppedEvent.class);
            assertEquals("procedures/lib", inside.module());
            assertTrue(session.source(runId, "procedures/lib").source().contains("double"));
            session.control(runId, DebugAction.CONTINUE);
            assertEquals(11, call.get(30, TimeUnit.SECONDS).value());
            assertEquals("OK", events.next(DebugEndedEvent.class).outcome());
            session.detach();
            assertFalse(session.isActive());
        }
    }

    @Test
    public void test_a_request_for_a_run_that_is_not_paused_is_refused() {
        try (var session = project.debug(event -> {
        })) {
            final var error = assertThrows(MppException.class, () -> session.stackTrace(UUID.randomUUID().toString()));
            assertTrue(error.hasCode(ErrorCode.DEBUG_RUN_NOT_PAUSED), error::getMessage);
        }
    }
}
