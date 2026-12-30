package org.ccg.mpp.ops.resource;

import org.ccg.mpp.ejson.elements.JsonObject;

public final class ServiceLifecycleHolder {
    private static final ServiceLifecycle NONE = new StoppedServices();
    private volatile ServiceLifecycle lifecycle = NONE;

    public void install(ServiceLifecycle installed) {
        lifecycle = installed;
    }

    public void reset() {
        lifecycle = NONE;
    }

    public void retire(String projectName, String name) {
        lifecycle.retire(projectName, name);
    }

    public void retireProject(String projectName) {
        lifecycle.retireProject(projectName);
    }

    public JsonObject instanceOf(String projectName, String name) {
        return lifecycle.instanceOf(projectName, name);
    }
}
