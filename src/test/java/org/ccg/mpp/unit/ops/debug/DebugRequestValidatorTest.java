package org.ccg.mpp.unit.ops.debug;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.ccg.mpp.ops.req.DebugAttachRequest;
import org.ccg.mpp.ops.req.DebugBreakpointSpec;
import org.ccg.mpp.ops.req.DebugConfigureRequest;
import org.ccg.mpp.ops.req.DebugControlRequest;
import org.ccg.mpp.ops.req.DebugDetachRequest;
import org.ccg.mpp.ops.req.DebugEvaluateRequest;
import org.ccg.mpp.ops.req.DebugScopesRequest;
import org.ccg.mpp.ops.req.DebugSetBreakpointsRequest;
import org.ccg.mpp.ops.req.DebugSourceRequest;
import org.ccg.mpp.ops.req.DebugStackTraceRequest;
import org.ccg.mpp.ops.req.DebugVariablesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.junit.jupiter.api.Test;

public class DebugRequestValidatorTest {
    private static final String SESSION = UUID.randomUUID().toString();
    private static final String RUN = UUID.randomUUID().toString();

    private static boolean valid(OperationRequest request) {
        return RequestValidator.validate(request).isValid();
    }

    private static String failure(OperationRequest request) {
        return RequestValidator.validate(request).getErrorMessage();
    }

    private static DebugSetBreakpointsRequest breakpoints(String procedure, List<DebugBreakpointSpec> specs) {
        final var request = new DebugSetBreakpointsRequest();
        request.setSessionId(SESSION);
        request.setProcedureName(procedure);
        request.setBreakpoints(specs);
        return request;
    }

    private static DebugControlRequest control(String runId, String action) {
        final var request = new DebugControlRequest();
        request.setSessionId(SESSION);
        request.setRunId(runId);
        request.setAction(action);
        return request;
    }

    @Test
    public void test_attach_checks_the_project_and_the_kinds() {
        final var attach = new DebugAttachRequest("shop");
        assertTrue(valid(attach));
        attach.setKinds(List.of("ENTRYPOINT", "TRIGGER"));
        assertTrue(valid(attach));
        attach.setKinds(List.of("NOPE"));
        assertTrue(failure(attach).contains("NOPE"));
        attach.setKinds(List.of("TRIGGER", "SERVICE"));
        assertTrue(failure(attach).contains("SERVICE"));
        assertFalse(valid(new DebugAttachRequest("x")));
    }

    @Test
    public void test_session_ids_must_be_uuids() {
        final var detach = new DebugDetachRequest();
        assertEquals("sessionId is required", failure(detach));
        detach.setSessionId("not-a-uuid");
        assertEquals("sessionId must be a UUID", failure(detach));
        detach.setSessionId(SESSION);
        assertTrue(valid(detach));
        final var configure = new DebugConfigureRequest();
        configure.setSessionId(SESSION);
        configure.setKinds(List.of("SCHEDULE"));
        assertTrue(valid(configure));
    }

    @Test
    public void test_breakpoints_are_bounded() {
        assertTrue(valid(breakpoints("getOrder", List.of(new DebugBreakpointSpec(3, "a > 1", ">= 2", "x {a}")))));
        assertTrue(valid(breakpoints("getOrder", List.of())));
        assertEquals("breakpoints is required", failure(breakpoints("getOrder", null)));
        assertFalse(valid(breakpoints("bad name!", List.of())));
        assertFalse(valid(breakpoints("getOrder", List.of(new DebugBreakpointSpec(0, null, null, null)))));
        assertFalse(valid(breakpoints("getOrder", List.of(new DebugBreakpointSpec(1, null, "sometimes", null)))));
        assertFalse(valid(breakpoints("getOrder", List.of(new DebugBreakpointSpec(1, "x".repeat(5000), null, null)))));
        final var many = new ArrayList<DebugBreakpointSpec>();
        for (var i = 1; i <= 1001; i++) {
            many.add(new DebugBreakpointSpec(i, null, null, null));
        }
        assertFalse(valid(breakpoints("getOrder", many)));
    }

    @Test
    public void test_breakpoints_name_exactly_one_of_a_procedure_and_a_script() {
        final var script = breakpoints(null, List.of(new DebugBreakpointSpec(2, null, null, null)));
        script.setScript("const a = 1;\nreturn a;");
        assertTrue(valid(script));
        script.setProcedureName("getOrder");
        assertEquals("exactly one of procedureName and script is required", failure(script));
        assertEquals("exactly one of procedureName and script is required", failure(breakpoints(null, List.of())));
        script.setProcedureName(null);
        script.setScript("  ");
        assertEquals("script must not be blank", failure(script));
        final var many = new ArrayList<DebugBreakpointSpec>();
        for (var i = 1; i <= 1001; i++) {
            many.add(new DebugBreakpointSpec(i, null, null, null));
        }
        script.setScript("return 1;");
        script.setBreakpoints(many);
        assertEquals("a procedure or script holds at most 1000 breakpoints", failure(script));
    }

    @Test
    public void test_control_needs_a_known_action_and_a_run_unless_pausing_the_session() {
        assertTrue(valid(control(RUN, "STEP_OVER")));
        assertTrue(valid(control(null, DebugControlRequest.PAUSE)));
        assertTrue(valid(control(RUN, DebugControlRequest.PAUSE)));
        assertFalse(valid(control(null, "CONTINUE")));
        assertFalse(valid(control(RUN, "JUMP")));
        assertFalse(valid(control(RUN, null)));
    }

    @Test
    public void test_inspections_need_a_run_and_sane_numbers() {
        final var stack = new DebugStackTraceRequest();
        stack.setSessionId(SESSION);
        stack.setRunId(RUN);
        assertTrue(valid(stack));
        stack.setLevels(-1);
        assertFalse(valid(stack));

        final var scopes = new DebugScopesRequest();
        scopes.setSessionId(SESSION);
        scopes.setRunId(RUN);
        scopes.setFrameId(-1);
        assertFalse(valid(scopes));

        final var variables = new DebugVariablesRequest();
        variables.setSessionId(SESSION);
        variables.setRunId(RUN);
        assertEquals("variablesReference must be 1 or more", failure(variables));
        variables.setVariablesReference(2);
        variables.setFilter("sideways");
        assertFalse(valid(variables));
        variables.setFilter("indexed");
        variables.setCount(-1);
        assertFalse(valid(variables));
        variables.setCount(10);
        assertTrue(valid(variables));

        final var evaluate = new DebugEvaluateRequest();
        evaluate.setSessionId(SESSION);
        evaluate.setRunId(RUN);
        assertEquals("expression is required", failure(evaluate));
        evaluate.setExpression("  ");
        assertFalse(valid(evaluate));
        evaluate.setExpression("a + 1");
        assertTrue(valid(evaluate));

        final var source = new DebugSourceRequest();
        source.setSessionId(SESSION);
        source.setRunId(RUN);
        assertEquals("module is required", failure(source));
        source.setModule("procedures/pricing");
        assertTrue(valid(source));
        source.setRunId(null);
        assertEquals("runId is required", failure(source));
    }
}
