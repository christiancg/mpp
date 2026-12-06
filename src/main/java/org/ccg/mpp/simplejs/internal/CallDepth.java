package org.ccg.mpp.simplejs.internal;

import org.ccg.mpp.simplejs.builtins.NativeDepth;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.ScriptLimitException;

public final class CallDepth {
    private final int maxCalls;
    private final int maxModules;
    private int calls;
    private int natives;
    private int modules;

    CallDepth(int maxCalls, int maxModules) {
        this.maxCalls = maxCalls;
        this.maxModules = maxModules;
    }

    public void enterCall() {
        if (maxCalls >= 0 && calls >= maxCalls) {
            throw new ScriptLimitException("Script exceeded its maximum call depth");
        }
        calls++;
    }

    public void exitCall() {
        calls--;
    }

    public void enterNative() {
        if (natives >= NativeDepth.MAX) {
            throw new RangeErrorException(NativeDepth.EXCEEDED);
        }
        natives++;
    }

    public void exitNative() {
        natives--;
    }

    public void enterModule() {
        if (maxModules >= 0 && modules >= maxModules) {
            throw new ScriptLimitException("Script exceeded its maximum module nesting depth");
        }
        modules++;
    }

    public void exitModule() {
        modules--;
    }
}
