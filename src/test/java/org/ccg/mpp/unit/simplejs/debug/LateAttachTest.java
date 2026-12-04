package org.ccg.mpp.unit.simplejs.debug;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.ccg.mpp.simplejs.debug.DebugPort;
import org.ccg.mpp.simplejs.debug.ResumeCommand;
import org.ccg.mpp.simplejs.debug.StopKind;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.junit.jupiter.api.Test;

public class LateAttachTest {
    @Test
    public void test_a_controller_attached_mid_loop_takes_over() throws Exception {
        final var port = new DebugPort();
        final var cancelled = new AtomicBoolean();
        final var controller = new ScriptedController(_ -> {
            cancelled.set(true);
            return ResumeCommand.CONTINUE;
        });
        controller.requestPause();
        final var limits = ResourceLimits.unlimited().withWallClockMillis(30_000);
        final var running = CompletableFuture.supplyAsync(
                () -> DebugRuns.run("let n = 0;\nwhile (true) {\n    n++;\n}", port, Map.of(), limits, cancelled::get));

        Thread.sleep(100);
        assertTrue(port.attach(controller));
        final var result = running.get(10, TimeUnit.SECONDS);

        assertEquals(ScriptErrorNames.CANCELLED, result.getErrorName());
        assertEquals(1, controller.stops.size());
        assertEquals(StopKind.PAUSE, controller.stops.getFirst().reason().kind());
        assertTrue(controller.stops.getFirst().frame().line() >= 2, controller.stops.toString());
    }
}
