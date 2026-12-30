package io.github.christiancg.mpp.client.debug;

import java.util.List;

public interface DebugSession extends AutoCloseable {
    String id();

    List<String> nodeIds();

    boolean isActive();

    List<String> configure(DebugOptions options);

    BreakpointsSet setBreakpoints(String procedureName, List<Breakpoint> breakpoints);

    BreakpointsSet clearBreakpoints(String procedureName);

    ScriptBreakpointsSet setScriptBreakpoints(String script, List<Breakpoint> breakpoints);

    void control(String runId, DebugAction action);

    void pause();

    StackTrace stackTrace(String runId);

    StackTrace stackTrace(String runId, int startFrame, int levels);

    List<DebugScope> scopes(String runId, int frameId);

    List<DebugVariable> variables(String runId, long variablesReference);

    List<DebugVariable> variables(String runId, long variablesReference, VariablesFilter filter, int start, int count);

    DebugEvaluation evaluate(String runId, int frameId, String expression);

    DebugSource source(String runId, String module);

    void detach();

    @Override
    void close();
}
