package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.simplejs.values.JsValue;

public final class ScriptDoubles {
    private JsValue fetchHandler;
    private JsValue netHandler;

    public JsValue fetchHandler() {
        return fetchHandler;
    }

    public void setFetchHandler(JsValue handler) {
        fetchHandler = handler;
    }

    public JsValue netHandler() {
        return netHandler;
    }

    public void setNetHandler(JsValue handler) {
        netHandler = handler;
    }
}
