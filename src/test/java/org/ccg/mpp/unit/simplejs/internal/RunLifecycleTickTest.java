package org.ccg.mpp.unit.simplejs.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.exceptions.ScriptCancelledException;
import org.ccg.mpp.simplejs.exceptions.ScriptLimitException;
import org.ccg.mpp.simplejs.exceptions.ScriptTimeoutException;
import org.ccg.mpp.simplejs.host.CancellationToken;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.Lexer;
import org.ccg.mpp.simplejs.internal.Parser;
import org.ccg.mpp.simplejs.internal.Session;
import org.junit.jupiter.api.Test;

public class RunLifecycleTickTest {
    private record Host(ResourceLimits limits, CancellationToken cancellation) implements HostBindings {
        @Override
        public JsonObject args() {
            return new JsonObject();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }

        @Override
        public Consumer<String> console() {
            return null;
        }
    }

    private static Session open(ResourceLimits limits, CancellationToken cancellation) {
        return Interpreter.open(Parser.parse(Lexer.lexWithPositions("1")), new Host(limits, cancellation));
    }

    @Test
    public void test_weighted_tick_decrements_the_budget_and_counts_instructions() {
        try (var session = open(new ResourceLimits(10_000, -1, -1, true), null)) {
            final var interpreter = session.getInterpreter();
            final var remaining = interpreter.getInstructionsRemaining();
            final var used = interpreter.getInstructionsUsed();
            interpreter.tick(1024);
            assertEquals(remaining - 1024, interpreter.getInstructionsRemaining());
            assertEquals(used + 1024, interpreter.getInstructionsUsed());
        }
    }

    @Test
    public void test_weighted_tick_throws_when_the_budget_cannot_cover_it() {
        try (var session = open(new ResourceLimits(10_000, -1, -1, true), null)) {
            final var interpreter = session.getInterpreter();
            interpreter.setInstructionsRemaining(1000);
            assertThrows(ScriptLimitException.class, () -> interpreter.tick(1024));
            assertEquals(0, interpreter.getInstructionsRemaining());
            assertThrows(ScriptLimitException.class, interpreter::tick);
        }
    }

    @Test
    public void test_weighted_tick_checks_cancellation_on_every_call() {
        final var cancelled = new AtomicBoolean();
        try (var session = open(new ResourceLimits(-1, -1, -1, true), cancelled::get)) {
            final var interpreter = session.getInterpreter();
            interpreter.tick(1024);
            cancelled.set(true);
            assertThrows(ScriptCancelledException.class, () -> interpreter.tick(1024));
        }
    }

    @Test
    public void test_weighted_tick_checks_the_deadline_on_every_call() throws InterruptedException {
        try (var session = open(new ResourceLimits(-1, 50, -1, true), null)) {
            final var interpreter = session.getInterpreter();
            Thread.sleep(100);
            assertThrows(ScriptTimeoutException.class, () -> interpreter.tick(1));
        }
    }

    @Test
    public void test_unweighted_tick_is_unchanged() {
        try (var session = open(new ResourceLimits(10_000, 50, -1, true), null)) {
            final var interpreter = session.getInterpreter();
            final var remaining = interpreter.getInstructionsRemaining();
            interpreter.setInstructionsUsed(1);
            interpreter.tick();
            assertEquals(remaining - 1, interpreter.getInstructionsRemaining());
            assertEquals(2, interpreter.getInstructionsUsed());
        }
    }

    @Test
    public void test_unlimited_budget_only_counts() {
        try (var session = open(ResourceLimits.unlimited(), null)) {
            final var interpreter = session.getInterpreter();
            final var used = interpreter.getInstructionsUsed();
            interpreter.tick(1024);
            assertEquals(-1, interpreter.getInstructionsRemaining());
            assertEquals(used + 1024, interpreter.getInstructionsUsed());
        }
    }
}
