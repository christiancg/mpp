package org.ccg.mpp.unit.ops.resp;

import java.util.List;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.resp.DebugAttachResponse;
import org.ccg.mpp.ops.resp.DebugCoverageResponse;
import org.ccg.mpp.ops.resp.DebugEndedEvent;
import org.ccg.mpp.ops.resp.DebugEvaluateResponse;
import org.ccg.mpp.ops.resp.DebugEventResponse;
import org.ccg.mpp.ops.resp.DebugFrame;
import org.ccg.mpp.ops.resp.DebugOutputEvent;
import org.ccg.mpp.ops.resp.DebugPlacedBreakpoint;
import org.ccg.mpp.ops.resp.DebugReleasedEvent;
import org.ccg.mpp.ops.resp.DebugScope;
import org.ccg.mpp.ops.resp.DebugScopesResponse;
import org.ccg.mpp.ops.resp.DebugScriptBreakpointsResponse;
import org.ccg.mpp.ops.resp.DebugSessionEndedResponse;
import org.ccg.mpp.ops.resp.DebugSetBreakpointsResponse;
import org.ccg.mpp.ops.resp.DebugSourceResponse;
import org.ccg.mpp.ops.resp.DebugStackTraceResponse;
import org.ccg.mpp.ops.resp.DebugStoppedEvent;
import org.ccg.mpp.ops.resp.DebugVariable;
import org.ccg.mpp.ops.resp.DebugVariablesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;

final class DebugResponseSamples {
    private static final String DEBUG_ID = "9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11";

    private DebugResponseSamples() {
    }

    static List<OperationResponse> all() {
        return List.of(new DebugAttachResponse(DEBUG_ID, List.of("local")),
                new DebugCoverageResponse(OperationType.DEBUG_CONFIGURE, "ok", List.of("local", "界")),
                new DebugSetBreakpointsResponse("p", 3L, "abc", List.of(new DebugPlacedBreakpoint(1, 2, true, null)),
                        List.of("local")),
                new DebugScriptBreakpointsResponse("c41d", List.of(new DebugPlacedBreakpoint(1, 7, true, null)),
                        List.of("local")),
                new DebugStackTraceResponse(List.of(new DebugFrame(0, "main", "procedures/p", 4, 1, null)), 1),
                new DebugScopesResponse(List.of(new DebugScope("Local", 1, false))),
                new DebugVariablesResponse(List.of(new DebugVariable("x", "\"界\"", "string", 0, 0, 0))),
                new DebugEvaluateResponse("42", "number", 0, 0),
                new DebugSourceResponse("procedures/p", "return 1;", "h"),
                new DebugEventResponse(DEBUG_ID, DebugEventResponse.CONTINUED, "run-5"),
                new DebugStoppedEvent(DEBUG_ID, "run-5",
                        new DebugStoppedEvent.Where("local", "TRIGGER", "p", "procedures/p", 4, 1), "step", List.of(),
                        true),
                new DebugOutputEvent(DEBUG_ID, "run-5", DebugOutputEvent.LOGPOINT, "x is 界"),
                new DebugEndedEvent(DEBUG_ID, "run-5", "ok"),
                new DebugReleasedEvent(DEBUG_ID, "run-5", DebugReleasedEvent.PAUSE_LIMIT),
                new DebugSessionEndedResponse(DEBUG_ID));
    }
}
