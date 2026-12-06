package org.ccg.mpp.simplejs.builtins.web;

import org.ccg.mpp.simplejs.values.JsValue;

public final class NativeObjects {
    private NativeObjects() {
    }

    public static <T> T state(JsValue value, Class<T> type) {
        return NativeClass.stateOf(value, type);
    }
}
