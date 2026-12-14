package org.ccg.mpp.ops.resource;

import org.ccg.mpp.ejson.elements.JsonObject;

public interface ServiceLifecycle {
    void retire(String projectName, String name);

    void retireProject(String projectName);

    JsonObject instanceOf(String projectName, String name);
}
