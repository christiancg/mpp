package org.ccg.mpp.simplejs.internal.interpreter;

import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.matchesLabel;

import java.util.Set;
import org.ccg.mpp.simplejs.internal.Completion;

enum LoopAction {
    CONTINUE_LOOP, BREAK_LOOP, PROPAGATE;

    static LoopAction of(Completion completion, Set<String> labels) {
        return switch (completion.kind()) {
            case NORMAL -> CONTINUE_LOOP;
            case CONTINUE -> matchesLabel(completion.label(), labels) ? CONTINUE_LOOP : PROPAGATE;
            case BREAK -> matchesLabel(completion.label(), labels) ? BREAK_LOOP : PROPAGATE;
            case RETURN -> PROPAGATE;
        };
    }
}
