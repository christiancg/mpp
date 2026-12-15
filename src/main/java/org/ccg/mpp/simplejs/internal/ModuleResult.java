package org.ccg.mpp.simplejs.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class ModuleResult {
    private JsValue last = JsUndefined.getInstance();
    private final Map<String, JsValue> namedExports = new LinkedHashMap<>();
    private JsValue exportDefault;
    private boolean hasReturn;
    private JsValue returnValue = JsUndefined.getInstance();

    public JsValue getExportDefault() {
        return exportDefault == null ? namedExports.get("default") : exportDefault;
    }

    public void setExportDefault(JsValue exportDefault) {
        this.exportDefault = exportDefault;
    }

    public boolean hasReturn() {
        return hasReturn;
    }

    public void setHasReturn(boolean hasReturn) {
        this.hasReturn = hasReturn;
    }

    public JsValue getLast() {
        return last;
    }

    public void setLast(JsValue last) {
        this.last = last;
    }

    public Map<String, JsValue> getNamedExports() {
        return namedExports;
    }

    public JsValue getReturnValue() {
        return returnValue;
    }

    public void setReturnValue(JsValue returnValue) {
        this.returnValue = returnValue;
    }
}
