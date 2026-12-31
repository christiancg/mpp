package org.ccg.mpp.ops.resource;

import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

final class StoppedServices implements ServiceLifecycle {
    static final String STOPPED = "STOPPED";

    @Override
    public void retire(String projectName, String name) {
    }

    @Override
    public void retireProject(String projectName) {
    }

    @Override
    public JsonObject instanceOf(String projectName, String name) {
        final var instance = new JsonObject();
        instance.add("state", new JsonString(STOPPED));
        instance.add("startedAt", JsonNull.INSTANCE);
        instance.add("pendingCallCount", new JsonNumber(0));
        instance.add("lastError", JsonNull.INSTANCE);
        return instance;
    }
}
