package org.ccg.mpp.simplejs.host;

@FunctionalInterface
public interface ServiceEndpoints {
    ServiceEndpoints NONE = (_, _) -> null;

    ServiceEndpoint open(String projectName, String name);
}
