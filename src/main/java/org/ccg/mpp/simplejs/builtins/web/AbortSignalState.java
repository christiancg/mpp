package org.ccg.mpp.simplejs.builtins.web;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class AbortSignalState extends EventTargetState {
    private final List<Runnable> algorithms = new ArrayList<>();
    private boolean aborted;
    private JsValue reason = JsUndefined.getInstance();
    private JsValue onabort = JsNull.getInstance();

    public boolean isAborted() {
        return aborted;
    }

    public JsValue getReason() {
        return reason;
    }

    JsValue getOnabort() {
        return onabort;
    }

    void setOnabort(JsValue onabort) {
        this.onabort = onabort;
    }

    public void onAbort(Runnable algorithm) {
        algorithms.add(algorithm);
    }

    public void forget(Runnable algorithm) {
        algorithms.remove(algorithm);
    }

    List<Runnable> markAborted(JsValue abortReason) {
        aborted = true;
        reason = abortReason;
        final var pending = new ArrayList<>(algorithms);
        algorithms.clear();
        return pending;
    }
}
