package org.ccg.mpp.unit.simplejs.builtins.buffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;

final class BufferScripts {
    private BufferScripts() {
    }

    static String eval(String source) {
        return JsCoercion.describe(Interpreter.run(source));
    }

    static void assertEval(String expected, String source) {
        assertEquals(expected, eval(source), source);
    }

    static String error(String expression) {
        return eval("(() => { try { " + expression
                + "; return 'no error'; } catch (e) { return e.name + ' ' + e.code; } })()");
    }
}
