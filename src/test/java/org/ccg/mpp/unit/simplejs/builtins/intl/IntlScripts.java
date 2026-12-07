package org.ccg.mpp.unit.simplejs.builtins.intl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;

final class IntlScripts {
    private IntlScripts() {
    }

    static String eval(String source) {
        return JsCoercion.toStr(Interpreter.run(source), null);
    }

    static void assertEval(String expected, String source) {
        assertEquals(expected, eval(source), source);
    }

    static String error(Class<? extends Throwable> type, String source) {
        return assertThrows(type, () -> Interpreter.run(source), source).getMessage();
    }
}
