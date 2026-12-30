package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ops.ScriptRunHistory;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRecord;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ScriptRunHistoryFailureKindsTest {
    private static final String KINDS = "scriptRunHistoryKinds";
    private static final String FAILURE_KINDS = "scriptRunHistoryFailureKinds";
    private final Configuration configuration = Configuration.getInstance();

    @BeforeEach
    void shippedDefaults() throws Exception {
        restoreDefaults();
    }

    @AfterEach
    void restoreDefaults() throws Exception {
        TestUtils.setPrivateField(configuration, KINDS, ConfigKey.SCRIPT_RUN_HISTORY_KINDS.defaultValue());
        TestUtils.setPrivateField(configuration, FAILURE_KINDS,
                ConfigKey.SCRIPT_RUN_HISTORY_FAILURE_KINDS.defaultValue());
    }

    private static ScriptRunRecord run(ScriptRunKind kind, String outcome) {
        return new ScriptRunRecord("run-1", kind, TestGlobals.PROJECT, "name", "proc", null, null, "u1", "u1", 0L, 1L,
                1, outcome, null, null, null, null, null, false);
    }

    @Test
    public void test_a_failed_entrypoint_is_recorded_with_the_shipped_defaults() {
        assertTrue(ScriptRunHistory.records(run(ScriptRunKind.ENTRYPOINT, ScriptRunRecord.OUTCOME_ERROR)));
        assertTrue(ScriptRunHistory.records(run(ScriptRunKind.MIDDLEWARE, ScriptRunRecord.OUTCOME_ERROR)));
    }

    @Test
    public void test_a_successful_entrypoint_is_not_recorded() {
        assertFalse(ScriptRunHistory.records(run(ScriptRunKind.ENTRYPOINT, ScriptRunRecord.OUTCOME_OK)));
        assertFalse(ScriptRunHistory.records(run(ScriptRunKind.MIDDLEWARE, ScriptRunRecord.OUTCOME_SKIPPED)));
    }

    @Test
    public void test_a_failed_run_script_is_not_recorded() {
        assertFalse(ScriptRunHistory.records(run(ScriptRunKind.RUN_SCRIPT, ScriptRunRecord.OUTCOME_ERROR)));
    }

    @Test
    public void test_a_listed_kind_is_recorded_whatever_its_outcome() throws Exception {
        TestUtils.setPrivateField(configuration, KINDS, "ENTRYPOINT");

        assertTrue(ScriptRunHistory.records(run(ScriptRunKind.ENTRYPOINT, ScriptRunRecord.OUTCOME_OK)));
        assertTrue(ScriptRunHistory.records(run(ScriptRunKind.ENTRYPOINT, ScriptRunRecord.OUTCOME_ERROR)));
    }

    @Test
    public void test_blank_failure_kinds_record_no_extra_failures() throws Exception {
        TestUtils.setPrivateField(configuration, FAILURE_KINDS, " ");

        assertFalse(ScriptRunHistory.records(run(ScriptRunKind.ENTRYPOINT, ScriptRunRecord.OUTCOME_ERROR)));
        assertTrue(ScriptRunHistory.records(run(ScriptRunKind.TRIGGER, ScriptRunRecord.OUTCOME_ERROR)));
    }

    @Test
    public void test_a_dead_letter_counts_as_failed() throws Exception {
        TestUtils.setPrivateField(configuration, FAILURE_KINDS, "trigger");
        TestUtils.setPrivateField(configuration, KINDS, "");

        assertTrue(ScriptRunHistory.records(run(ScriptRunKind.TRIGGER, ScriptRunRecord.OUTCOME_DEAD_LETTERED)));
        assertFalse(ScriptRunHistory.records(run(ScriptRunKind.TRIGGER, ScriptRunRecord.OUTCOME_OK)));
    }
}
