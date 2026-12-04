package org.ccg.mpp.unit.simplejs.debug;

import static org.ccg.mpp.unit.simplejs.debug.DebugRuns.MAIN;
import static org.ccg.mpp.unit.simplejs.debug.ScriptedController.line;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.debug.BreakpointSpec;
import org.ccg.mpp.simplejs.debug.HitCondition;
import org.ccg.mpp.simplejs.debug.StopKind;
import org.junit.jupiter.api.Test;

public class StepperBreakpointTest {
    private static final String COUNTING = """
            let a = 1;
            let b = a + 1;
            return b;
            """;
    private static final String LOOP = """
            let total = 0;
            for (let i = 0; i < 5; i++) {
                total += i;
            }
            return total;
            """;
    private static final String LIBRARY = """
            export function double(x) {
                const y = x * 2;
                return y;
            }
            """;
    private static final String IMPORTER = """
            import { double } from "procedures/lib";
            return double(4);
            """;

    @Test
    public void test_pauses_on_a_breakpoint_in_the_main_procedure() {
        final var controller = ScriptedController.continuing().breakAt(MAIN, line(7, 2));

        final var result = DebugRuns.run(COUNTING, controller);

        assertFalse(result.isError(), result.getErrorMessage());
        assertEquals(2d, DebugRuns.number(result));
        assertEquals(List.of(2), controller.stoppedLines());
        final var reason = controller.stops.getFirst().reason();
        assertEquals(StopKind.BREAKPOINT, reason.kind());
        assertEquals(List.of(7), reason.breakpointIds());
        assertEquals(MAIN, controller.stops.getFirst().frame().module());
    }

    @Test
    public void test_pauses_on_a_breakpoint_in_an_imported_procedure() {
        final var controller = ScriptedController.continuing().breakAt("procedures/lib", line(1, 2));

        final var result = DebugRuns.run(IMPORTER, controller, Map.of("lib", LIBRARY));

        assertFalse(result.isError(), result.getErrorMessage());
        assertEquals(8d, DebugRuns.number(result));
        assertEquals(List.of(2), controller.stoppedLines());
        assertEquals(List.of("procedures/lib"), controller.stoppedModules());
    }

    @Test
    public void test_runs_through_when_no_breakpoint_matches() {
        final var controller = ScriptedController.continuing().breakAt(MAIN, line(1, 50));

        final var result = DebugRuns.run(COUNTING, controller);

        assertFalse(result.isError(), result.getErrorMessage());
        assertTrue(controller.stops.isEmpty());
    }

    @Test
    public void test_a_condition_that_is_false_does_not_pause() {
        final var controller = ScriptedController.continuing().breakAt(MAIN,
                new BreakpointSpec(1, 2, "a > 5", null, null));

        DebugRuns.run(COUNTING, controller);

        assertTrue(controller.stops.isEmpty());
    }

    @Test
    public void test_a_condition_that_is_true_pauses() {
        final var controller = ScriptedController.continuing().breakAt(MAIN,
                new BreakpointSpec(1, 2, "a === 1", null, null));

        DebugRuns.run(COUNTING, controller);

        assertEquals(List.of(2), controller.stoppedLines());
        assertNull(controller.stops.getFirst().reason().conditionError());
    }

    @Test
    public void test_a_condition_that_throws_pauses_and_reports_the_condition_error() {
        final var controller = ScriptedController.continuing().breakAt(MAIN,
                new BreakpointSpec(1, 2, "missing.field", null, null));

        final var result = DebugRuns.run(COUNTING, controller);

        assertFalse(result.isError(), result.getErrorMessage());
        assertEquals(List.of(2), controller.stoppedLines());
        assertTrue(controller.stops.getFirst().reason().conditionError().startsWith("ReferenceError"),
                controller.stops.getFirst().reason().conditionError());
    }

    @Test
    public void test_a_hit_condition_pauses_from_the_third_hit() {
        final var controller = ScriptedController.continuing().breakAt(MAIN,
                new BreakpointSpec(1, 3, null, HitCondition.parse("3"), null));

        final var result = DebugRuns.run(LOOP, controller);

        assertEquals(10d, DebugRuns.number(result));
        assertEquals(List.of(3, 3, 3), controller.stoppedLines());
    }

    @Test
    public void test_an_exact_hit_condition_pauses_once() {
        final var controller = ScriptedController.continuing().breakAt(MAIN,
                new BreakpointSpec(1, 3, null, HitCondition.parse("== 2"), null));

        DebugRuns.run(LOOP, controller);

        assertEquals(List.of(3), controller.stoppedLines());
    }

    @Test
    public void test_a_logpoint_reports_its_interpolated_text_and_does_not_pause() {
        final var controller = ScriptedController.continuing().breakAt(MAIN,
                new BreakpointSpec(1, 3, null, null, "i is {i}, total {total} {nope.x}"));

        final var result = DebugRuns.run(LOOP, controller);

        assertEquals(10d, DebugRuns.number(result));
        assertTrue(controller.stops.isEmpty());
        assertEquals(5, controller.logpoints.size());
        assertTrue(controller.logpoints.getFirst().startsWith(MAIN + ":3 i is 0, total 0 {ReferenceError"),
                controller.logpoints.getFirst());
    }

    @Test
    public void test_several_statements_on_one_line_pause_once() {
        final var controller = ScriptedController.continuing().breakAt(MAIN, line(1, 1));

        final var result = DebugRuns.run("let a = 1; let b = 2; let c = 3;\nreturn a + b + c;", controller);

        assertEquals(6d, DebugRuns.number(result));
        assertEquals(List.of(1), controller.stoppedLines());
    }

    @Test
    public void test_a_loop_body_on_its_own_line_pauses_every_iteration() {
        final var controller = ScriptedController.continuing().breakAt(MAIN, line(1, 3));

        DebugRuns.run(LOOP, controller);

        assertEquals(List.of(3, 3, 3, 3, 3), controller.stoppedLines());
    }

    @Test
    public void test_a_breakpoint_in_ad_hoc_main_never_fires_but_its_imports_do() {
        final var mainOnly = ScriptedController.continuing().breakAt(MAIN, line(1, 2));
        DebugRuns.runAdHoc(IMPORTER, mainOnly, Map.of("lib", LIBRARY));
        assertTrue(mainOnly.stops.isEmpty());

        final var library = ScriptedController.continuing().breakAt("procedures/lib", line(1, 2));
        final var result = DebugRuns.runAdHoc(IMPORTER, library, Map.of("lib", LIBRARY));

        assertEquals(8d, DebugRuns.number(result));
        assertEquals(List.of("procedures/lib"), library.stoppedModules());
    }

    @Test
    public void test_hit_conditions_parse_every_operator() {
        assertNull(HitCondition.parse(" "));
        assertTrue(HitCondition.parse("> 2").accepts(3));
        assertFalse(HitCondition.parse("> 2").accepts(2));
        assertTrue(HitCondition.parse("<3").accepts(2));
        assertTrue(HitCondition.parse("<= 3").accepts(3));
        assertTrue(HitCondition.parse("=== 4").accepts(4));
        assertTrue(HitCondition.parse("% 2").accepts(4));
        assertFalse(HitCondition.parse("% 2").accepts(3));
        assertThrows(IllegalArgumentException.class, () -> HitCondition.parse("every other"));
        assertThrows(IllegalArgumentException.class, () -> HitCondition.parse("% 0"));
    }

    @Test
    public void test_every_hit_condition_is_valid_however_it_is_built() {
        final var strict = new HitCondition("===", 4);
        assertEquals("==", strict.operator());
        assertTrue(strict.accepts(4));
        assertFalse(strict.accepts(5));
        assertEquals("== 4", HitCondition.parse("=== 4").text());
        assertEquals(HitCondition.parse(HitCondition.parse("=== 4").text()), HitCondition.parse("=== 4"));
        assertThrows(IllegalArgumentException.class, () -> new HitCondition("!=", 3));
        assertThrows(IllegalArgumentException.class, () -> new HitCondition(null, 3));
        assertThrows(IllegalArgumentException.class, () -> new HitCondition(">=", -1));
        assertThrows(IllegalArgumentException.class, () -> new HitCondition("%", 0));
    }
}
