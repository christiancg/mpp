package org.ccg.mpp.simplejs.internal.debug;

import org.ccg.mpp.simplejs.debug.DebugEvaluationException;
import org.ccg.mpp.simplejs.debug.DebugLimits;
import org.ccg.mpp.simplejs.exceptions.ScriptAbortException;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.Lexer;
import org.ccg.mpp.simplejs.internal.Parser;
import org.ccg.mpp.simplejs.nodes.Expression;
import org.ccg.mpp.simplejs.values.JsValue;

final class WatchEvaluator {
    private WatchEvaluator() {
    }

    static JsValue evaluate(Interpreter interpreter, Environment environment, String expression) {
        if (environment == null) {
            throw new DebugEvaluationException("Error", "This frame has no scope to evaluate in");
        }
        if (expression.length() > DebugLimits.MAX_EXPRESSION_CHARS) {
            throw new DebugEvaluationException("RangeError",
                    "An expression is at most " + DebugLimits.MAX_EXPRESSION_CHARS + " characters");
        }
        final var parsed = parse(expression);
        try {
            return interpreter.eval(parsed, environment);
        } catch (ScriptAbortException abort) {
            throw abort;
        } catch (RuntimeException failure) {
            final var description = ErrorDescription.of(failure);
            throw new DebugEvaluationException(description.name(), description.message());
        }
    }

    private static Expression parse(String expression) {
        try {
            return Parser.parseExpression(Lexer.lexWithPositions(expression));
        } catch (ScriptAbortException abort) {
            throw abort;
        } catch (RuntimeException failure) {
            throw new DebugEvaluationException("SyntaxError", failure.getMessage());
        }
    }
}
