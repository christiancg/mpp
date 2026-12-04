package org.ccg.mpp.simplejs.debug;

import java.util.List;

public interface PausedRun {
    StopReason reason();

    StackFrameView topFrame();

    int totalFrames();

    List<StackFrameView> stackTrace(int startFrame, int levels);

    List<ScopeView> scopes(int frameId);

    List<VariableView> variables(int reference, String filter, int start, int count);

    VariableView evaluate(int frameId, String expression);

    String source(String module);
}
