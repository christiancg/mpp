package org.ccg.mpp.unit.ops.req.validations;

import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.junit.jupiter.api.Test;

public class ScriptingRequestValidatorTest {
    @Test
    public void validate_runScript_valid() {
        assertTrue(RequestValidator.validate(new org.ccg.mpp.ops.req.RunScriptRequest("myProject", "return 1;", null))
                .isValid());
    }

    @Test
    public void validate_runScript_missingScript_returnsFail() {
        assertFalse(
                RequestValidator.validate(new org.ccg.mpp.ops.req.RunScriptRequest("myProject", null, null)).isValid());
    }

    @Test
    public void validate_runScript_blankScript_returnsFail() {
        assertFalse(RequestValidator.validate(new org.ccg.mpp.ops.req.RunScriptRequest("myProject", "   ", null))
                .isValid());
    }

    @Test
    public void validate_listTriggerRuns_withoutStatus_returnsOk() {
        assertTrue(RequestValidator.validate(new org.ccg.mpp.ops.req.ListTriggerRunsRequest()).isValid());
    }

    @Test
    public void validate_listTriggerRuns_withKnownStatus_returnsOk() {
        final var request = new org.ccg.mpp.ops.req.ListTriggerRunsRequest();
        request.setStatus("dead_lettered");
        assertTrue(RequestValidator.validate(request).isValid());
    }

    @Test
    public void validate_listTriggerRuns_withUnknownStatus_returnsFail() {
        final var request = new org.ccg.mpp.ops.req.ListTriggerRunsRequest();
        request.setStatus("sideways");
        assertFalse(RequestValidator.validate(request).isValid());
    }

    @Test
    public void validate_resolveTriggerRun_withBlankRunId_returnsFail() {
        final var request = new org.ccg.mpp.ops.req.ResolveTriggerRunRequest();
        request.setDecision("REPLAY");
        assertFalse(RequestValidator.validate(request).isValid());
    }

    @Test
    public void validate_resolveTriggerRun_withUnknownDecision_returnsFail() {
        final var request = new org.ccg.mpp.ops.req.ResolveTriggerRunRequest();
        request.setRunId("abc");
        request.setDecision("MAYBE");
        assertFalse(RequestValidator.validate(request).isValid());
    }

    @Test
    public void validate_resolveTriggerRun_withReplayDecision_returnsOk() {
        final var request = new org.ccg.mpp.ops.req.ResolveTriggerRunRequest();
        request.setRunId("abc");
        request.setDecision("DISCARD");
        assertTrue(RequestValidator.validate(request).isValid());
    }
}
