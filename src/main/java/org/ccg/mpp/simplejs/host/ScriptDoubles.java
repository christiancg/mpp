package org.ccg.mpp.simplejs.host;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.simplejs.values.JsValue;

public final class ScriptDoubles {
    private JsValue fetchHandler;
    private JsValue netHandler;
    private Map<String, JsValue> resources;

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

    public boolean hasResource(String name) {
        return resources != null && resources.containsKey(name);
    }

    public JsValue resource(String name) {
        return resources == null ? null : resources.get(name);
    }

    public Set<String> resourceNames() {
        return resources == null ? Set.of() : Set.copyOf(resources.keySet());
    }

    public void setResource(String name, JsValue value) {
        if (resources == null) {
            resources = new HashMap<>();
        }
        resources.put(name, value);
    }

    public void clearResource(String name) {
        if (resources != null) {
            resources.remove(name);
        }
    }
}
