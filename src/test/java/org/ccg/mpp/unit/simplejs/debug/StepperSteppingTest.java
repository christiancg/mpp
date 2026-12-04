package org.ccg.mpp.unit.simplejs.debug;

import static org.ccg.mpp.unit.simplejs.debug.DebugRuns.MAIN;
import static org.ccg.mpp.unit.simplejs.debug.ScriptedController.line;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.debug.StopKind;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.junit.jupiter.api.Test;

public class StepperSteppingTest {
    private static final String CALLS = """
            function inner(x) {
                const doubled = x * 2;
                return doubled;
            }
            const start = 1;
            const value = inner(start);
            const after = value + 1;
            return after;
            """;
    private static final String ASYNC = """
            async function load() {
                const first = await Promise.resolve(1);
                const second = first + 1;
                return second;
            }
            const result = await load();
            return result;
            """;

    private static ScriptedController stepping(ResumeCommand... commands) {
        final var queue = new ArrayDeque<>(List.of(commands));
        return new ScriptedController(_ -> queue.isEmpty() ? ResumeCommand.CONTINUE : queue.poll());
    }

    @Test
    public void test_step_over_does_not_enter_a_call() {
        final var controller = stepping(ResumeCommand.STEP_OVER).breakAt(MAIN, line(1, 6));

        final var result = DebugRuns.run(CALLS, controller);

        assertEquals(3d, DebugRuns.number(result));
        assertEquals(List.of(6, 7), controller.stoppedLines());
        assertEquals(StopKind.STEP, controller.stops.get(1).reason().kind());
    }

    @Test
    public void test_step_into_enters_the_called_function() {
        final var controller = stepping(ResumeCommand.STEP_INTO).breakAt(MAIN, line(1, 6));

        DebugRuns.run(CALLS, controller);

        assertEquals(List.of(6, 2), controller.stoppedLines());
        assertEquals("inner", controller.stops.get(1).frame().name());
    }

    @Test
    public void test_step_out_stops_in_the_caller() {
        final var controller = stepping(ResumeCommand.STEP_OUT).breakAt(MAIN, line(1, 2));

        DebugRuns.run(CALLS, controller);

        assertEquals(List.of(2, 7), controller.stoppedLines());
    }

    @Test
    public void test_step_over_an_await_stops_on_the_next_line_of_the_same_function() {
        final var controller = stepping(ResumeCommand.STEP_OVER).breakAt(MAIN, line(1, 2));

        final var result = DebugRuns.run(ASYNC, controller);

        assertFalse(result.isError(), result.getErrorMessage());
        assertEquals(2d, DebugRuns.number(result));
        assertEquals(List.of(2, 3), controller.stoppedLines());
    }

    @Test
    public void test_stepping_past_the_end_of_a_coroutine_stops_at_the_next_statement() {
        final var controller = stepping(ResumeCommand.STEP_OVER).breakAt(MAIN, line(1, 4));

        final var result = DebugRuns.run(ASYNC, controller);

        assertEquals(2d, DebugRuns.number(result));
        assertEquals(List.of(4, 7), controller.stoppedLines());
    }

    @Test
    public void test_a_pause_request_stops_at_the_next_statement() {
        final var controller = ScriptedController.continuing();
        controller.requestPause();

        DebugRuns.run(CALLS, controller);

        assertEquals(1, controller.stops.size());
        assertEquals(StopKind.PAUSE, controller.stops.getFirst().reason().kind());
    }

    @Test
    public void test_release_runs_to_the_end_without_pausing_again() {
        final var controller = stepping(ResumeCommand.RELEASE).breakAt(MAIN, line(1, 3));
        final var loop = """
                let total = 0;
                for (let i = 0; i < 5; i++) {
                    total += i;
                }
                return total;
                """;

        final var result = DebugRuns.run(loop, controller);

        assertEquals(10d, DebugRuns.number(result));
        assertEquals(List.of(3), controller.stoppedLines());
    }

    @Test
    public void test_a_controller_detached_during_a_pause_stops_pausing() {
        final var port = DebugRuns.attachedPort(null);
        final var holder = new ScriptedController[1];
        holder[0] = new ScriptedController(_ -> {
            port.detach(holder[0]);
            return ResumeCommand.CONTINUE;
        }).breakAt(MAIN, line(1, 3));
        port.attach(holder[0]);
        final var loop = """
                let total = 0;
                for (let i = 0; i < 5; i++) {
                    total += i;
                }
                return total;
                """;

        final var result = DebugRuns.run(loop, port, Map.of(), ResourceLimits.unlimited(), null);

        assertEquals(10d, DebugRuns.number(result));
        assertEquals(List.of(3), holder[0].stoppedLines());
    }
}
