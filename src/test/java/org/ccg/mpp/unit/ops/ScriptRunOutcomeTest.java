package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.ops.ScriptRunRecord;
import org.ccg.mpp.simplejs.host.ScriptErrorNames;
import org.junit.jupiter.api.Test;

public class ScriptRunOutcomeTest {
    @Test
    public void test_a_cancelled_run_is_not_recorded_as_a_failure() {
        assertEquals("OK", ScriptRunRecord.outcomeOf(null));
        assertEquals("CANCELLED", ScriptRunRecord.outcomeOf(ScriptErrorNames.CANCELLED));
        assertEquals("ERROR", ScriptRunRecord.outcomeOf("TypeError"));
    }
}
