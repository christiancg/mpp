package org.ccg.mpp.simplejs.host;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class TestRunSlot {
    private JsValue runner;
    private JsPromise report;

    public void register(JsValue testRunner) {
        if (runner == null) {
            runner = testRunner;
        }
    }

    public boolean hasTests() {
        return runner != null;
    }

    public JsPromise start(InterpreterOps ops) {
        if (report == null) {
            final var started = ops.call(runner, JsUndefined.getInstance(), List.of());
            if (!(started instanceof JsPromise promise)) {
                throw new IllegalStateException("the test runner did not answer a promise");
            }
            promise.markHandled();
            report = promise;
        }
        return report;
    }

    public JsPromise report() {
        return report;
    }
}
