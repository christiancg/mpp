package org.ccg.mpp.unit.simplejs.debug;

import static org.ccg.mpp.unit.simplejs.debug.DebugRuns.MAIN;
import static org.ccg.mpp.unit.simplejs.debug.InspectionProbe.inspecting;
import static org.ccg.mpp.unit.simplejs.debug.ScriptedController.line;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.debug.DebugEvaluationException;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.junit.jupiter.api.Test;

public class WatchEvaluatorTest {
    private static final String CALL = """
            function f(x) {
                const y = x;
                return y;
            }
            const start = 1;
            return f(start + 3);
            """;

    @Test
    public void test_evaluates_in_the_selected_frame() {
        final var values = new ArrayList<String>();
        final var controller = inspecting(InspectionProbe.create(), run -> {
            values.add(run.evaluate(0, "x * 3").value());
            values.add(run.evaluate(1, "start").value());
        }).breakAt(MAIN, line(1, 2));

        DebugRuns.run(CALL, controller);

        assertEquals(List.of("12", "1"), values);
    }

    @Test
    public void test_an_assignment_changes_the_binding() {
        final var controller = inspecting(InspectionProbe.create(), run -> run.evaluate(0, "x = 10")).breakAt(MAIN,
                line(1, 2));

        final var result = DebugRuns.run(CALL, controller);

        assertEquals(10d, DebugRuns.number(result));
    }

    @Test
    public void test_a_thrown_error_is_returned_not_raised() {
        final var failures = new ArrayList<DebugEvaluationException>();
        final var controller = inspecting(InspectionProbe.create(),
                run -> failures.add(assertThrows(DebugEvaluationException.class, () -> run.evaluate(0, "null.boom"))))
                .breakAt(MAIN, line(1, 2));

        final var result = DebugRuns.run(CALL, controller);

        assertFalse(result.isError(), result.getErrorMessage());
        assertEquals("TypeError", failures.getFirst().errorName());
    }

    @Test
    public void test_await_yield_and_broken_syntax_are_refused() {
        final var names = new ArrayList<String>();
        final var controller = inspecting(InspectionProbe.create(), run -> {
            for (final var expression : List.of("await 1", "1 +", "a b", "x".repeat(5000))) {
                names.add(assertThrows(DebugEvaluationException.class, () -> run.evaluate(0, expression)).errorName());
            }
        }).breakAt(MAIN, line(1, 2));

        DebugRuns.run(CALL, controller);

        assertEquals(List.of("SyntaxError", "SyntaxError", "SyntaxError", "RangeError"), names);
    }

    @Test
    public void test_breakpoints_do_not_fire_during_evaluation() {
        final var values = new ArrayList<String>();
        final var probe = InspectionProbe.create();
        final var controller = inspecting(probe, run -> values.add(run.evaluate(0, "helper()").value())).breakAt(MAIN,
                line(1, 2), line(2, 4));
        final var source = """
                function helper() {
                    return 7;
                }
                const a = 1;
                return a;
                """;

        DebugRuns.run(source, controller);

        assertEquals(List.of(4), controller.stoppedLines());
        assertEquals(List.of("7"), values);
    }

    @Test
    public void test_exhausting_the_budget_during_evaluation_ends_the_run_with_a_limit_error() {
        final var controller = inspecting(InspectionProbe.create(),
                run -> run.evaluate(0, "(() => { let s = 0; while (true) { s++; } })()")).breakAt(MAIN, line(1, 2));
        final var limits = new ResourceLimits(20_000L, -1L, -1, true);

        final var result = DebugRuns.run(CALL, controller, Map.of(), limits);

        assertTrue(result.isError());
        assertEquals(ScriptErrorNames.LIMIT, result.getErrorName());
    }
}
