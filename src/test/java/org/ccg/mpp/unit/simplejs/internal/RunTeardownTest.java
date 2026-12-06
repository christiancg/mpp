package org.ccg.mpp.unit.simplejs.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.internal.Coroutine;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.Lexer;
import org.ccg.mpp.simplejs.internal.Parser;
import org.ccg.mpp.simplejs.internal.Session;
import org.junit.jupiter.api.Test;

public class RunTeardownTest {
    private record Bindings(ResourceLimits limits, Consumer<String> console) implements HostBindings {
        @Override
        public JsonObject args() {
            return new JsonObject();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }
    }

    private static Session openSession() {
        return Interpreter.open(Parser.parse(Lexer.lexWithPositions("export default () => 1;")),
                new Bindings(ResourceLimits.unlimited(), null));
    }

    private static Coroutine failingCoroutine() {
        final var coroutine = mock(Coroutine.class);
        when(coroutine.isDone()).thenThrow(new StackOverflowError("cancelling failed"));
        return coroutine;
    }

    @Test
    public void test_run_resources_close_even_when_cancelling_coroutines_fails() {
        final var session = openSession();
        final var closed = new AtomicInteger();
        session.getInterpreter().getRunResources().register(closed::incrementAndGet);
        session.getInterpreter().getCoroutines().add(failingCoroutine());

        assertThrows(StackOverflowError.class, session::close);

        assertEquals(1, closed.get());
        assertTrue(session.getInterpreter().getRunResources().isClosed());
    }

    @Test
    public void test_end_run_closes_the_run_resources_once() {
        final var session = openSession();
        final var closed = new AtomicInteger();
        session.getInterpreter().getRunResources().register(closed::incrementAndGet);

        session.close();
        session.getInterpreter().endRun();

        assertEquals(1, closed.get());
    }
}
