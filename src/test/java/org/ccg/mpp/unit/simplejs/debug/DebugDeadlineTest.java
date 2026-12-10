package org.ccg.mpp.unit.simplejs.debug;

import static org.ccg.mpp.unit.simplejs.debug.DebugRuns.MAIN;
import static org.ccg.mpp.unit.simplejs.debug.ScriptedController.line;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class DebugDeadlineTest {
    private static final long TIMEOUT_MS = 1000;
    private static final long PAUSE_MS = 1500;
    private static final String LOOP = """
            let b = 2;
            let a = 1;
            for (let i = 0; i < 100; i++) { b += i; }
            return b;
            """;

    @BeforeAll
    public static void warmUpTheEngineSoNoBudgetPaysForItsColdStart() {
        DebugRuns.run(LOOP, null);
    }

    private static ScriptedController sleeping() {
        return new ScriptedController(_ -> {
            pauseFor();
            return ResumeCommand.CONTINUE;
        });
    }

    private static void pauseFor() {
        try {
            Thread.sleep(PAUSE_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static ResourceLimits timed() {
        return ResourceLimits.unlimited().withWallClockMillis(TIMEOUT_MS);
    }

    @Test
    public void test_a_pause_longer_than_the_timeout_does_not_time_the_run_out() {
        final var controller = sleeping().breakAt(MAIN, line(1, 2));

        final var result = DebugRuns.run(LOOP, controller, Map.of(), timed());

        assertFalse(result.isError(), result.getErrorMessage());
        assertEquals(4952d, DebugRuns.number(result));
    }

    @Test
    public void test_paused_millis_are_reported_on_the_port() {
        final var controller = sleeping().breakAt(MAIN, line(1, 2));
        final var port = DebugRuns.attachedPort(controller);

        DebugRuns.run(LOOP, port, Map.of(), timed(), null);

        assertTrue(port.pausedMillis() >= PAUSE_MS - 50, Long.toString(port.pausedMillis()));
    }

    @Test
    public void test_a_pause_inside_async_code_does_not_time_out_a_later_timer() {
        final var controller = sleeping().breakAt(MAIN, line(1, 3));
        final var source = """
                async function work() {
                    await new Promise((resolve) => setTimeout(resolve, 20));
                    const marker = 1;
                    await new Promise((resolve) => setTimeout(resolve, 100));
                    return marker;
                }
                return await work();
                """;

        final var result = DebugRuns.run(source, controller, Map.of(), timed());

        assertFalse(result.isError(), result.getErrorMessage());
        assertEquals(1d, DebugRuns.number(result));
    }

    @Test
    public void test_cancelling_a_paused_run_aborts_it() {
        final var cancelled = new AtomicBoolean();
        final var controller = new ScriptedController(_ -> {
            cancelled.set(true);
            return ResumeCommand.CONTINUE;
        }).breakAt(MAIN, line(1, 2));

        final var result = DebugRuns.run(LOOP, DebugRuns.attachedPort(controller), Map.of(), ResourceLimits.unlimited(),
                cancelled::get);

        assertTrue(result.isError());
        assertEquals(ScriptErrorNames.CANCELLED, result.getErrorName());
    }

    @Test
    public void test_without_a_pause_the_timeout_still_applies() {
        final var source = "let n = 0;\nwhile (true) { n++; }";

        final var result = DebugRuns.run(source, ScriptedController.continuing(), Map.of(), timed());

        assertTrue(result.isError());
        assertEquals(ScriptErrorNames.TIMEOUT, result.getErrorName());
    }
}
