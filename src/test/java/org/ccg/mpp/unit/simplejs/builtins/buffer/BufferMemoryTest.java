package org.ccg.mpp.unit.simplejs.builtins.buffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.BeforeTriggerHostBindings;
import org.ccg.mpp.simplejs.host.PipelineHostBindings;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;

public class BufferMemoryTest {
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final long BUDGET = 1024L * 1024;

    private static ResourceLimits limits() {
        return new ResourceLimits(-1, 30_000L, 200, BUDGET);
    }

    @Test
    public void test_a_huge_alloc_stops_the_run_with_the_budget_error() {
        final var result = simpleJs.run("try { Buffer.alloc(8 * 1024 * 1024); } catch (e) { return 'caught'; }",
                new SimpleHostBindings(new JsonObject(), null, null, limits()));
        assertTrue(result.isError(), "the budget stop is not catchable");
        assertEquals(ScriptErrorNames.MEMORY, result.getErrorName(), result.getErrorMessage());
    }

    @Test
    public void test_a_huge_from_stops_the_run_too() {
        final var result = simpleJs.run("const big = 'x'.repeat(400000); return Buffer.from(big + big + big).length;",
                new SimpleHostBindings(new JsonObject(), null, null, limits()));
        assertTrue(result.isError());
        assertEquals(ScriptErrorNames.MEMORY, result.getErrorName(), result.getErrorMessage());
    }

    @Test
    public void test_buffer_and_path_work_in_a_before_trigger_and_a_pipeline_script() {
        final var source = "import path from 'path'; import { Buffer as B } from 'buffer';"
                + " return B.from(path.join('/a', 'b')).toString('base64');";
        final var trigger = simpleJs.run(source, BeforeTriggerHostBindings.live(null, limits(), null));
        assertFalse(trigger.isError(), trigger.getErrorMessage());
        assertEquals("L2EvYg==", trigger.getValue().asJsonString().getValue());
        final var pipeline = simpleJs.run(source, PipelineHostBindings.of(limits()));
        assertFalse(pipeline.isError(), pipeline.getErrorMessage());
        assertEquals("L2EvYg==", pipeline.getValue().asJsonString().getValue());
    }

    @Test
    public void test_the_buffer_module_shape() {
        final var result = simpleJs.run(
                "import * as buffer from 'node:buffer';"
                        + " let unsupported; try { buffer.transcode(); } catch (e) { unsupported = e.message; }"
                        + " return [buffer.Buffer === Buffer, buffer.kMaxLength === buffer.constants.MAX_LENGTH,"
                        + " typeof buffer.constants.MAX_STRING_LENGTH, unsupported].join('|');",
                SimpleHostBindings.empty());
        assertEquals("true|true|number|buffer.transcode is not supported", result.getValue().asJsonString().getValue(),
                result.getErrorMessage());
    }
}
