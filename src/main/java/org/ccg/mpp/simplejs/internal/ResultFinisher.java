package org.ccg.mpp.simplejs.internal;

import org.ccg.mpp.simplejs.builtins.InterpreterOps;

@FunctionalInterface
public interface ResultFinisher<T> {
    T finish(ProgramOutcome outcome, InterpreterOps ops);
}
