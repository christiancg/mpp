package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.protocol.Operation;
import io.github.christiancg.mpp.client.shared.SharedModuleDefinition;
import tools.jackson.databind.node.ObjectNode;

public final class SharedModuleRequestEncoder {
    private static final String NAME = "name";
    private static final String INCLUDE_SOURCE = "includeSource";

    private SharedModuleRequestEncoder() {
    }

    public static ObjectNode save(SharedModuleDefinition module) {
        final var request = RequestEncoder.of(Operation.SAVE_SHARED_MODULE).put(NAME, module.name()).put("script",
                module.source());
        if (module.allProjects()) {
            request.put("allProjects", true);
        } else {
            final var projects = request.putArray("projects");
            module.projects().forEach(projects::add);
        }
        module.description().ifPresent(description -> request.put("description", description));
        module.enabled().ifPresent(enabled -> request.put("enabled", enabled));
        module.ifVersion().ifPresent(version -> request.put("ifVersion", version));
        return request;
    }

    public static ObjectNode delete(String name) {
        return RequestEncoder.of(Operation.DELETE_SHARED_MODULE).put(NAME, name);
    }

    public static ObjectNode list() {
        return RequestEncoder.of(Operation.LIST_SHARED_MODULES);
    }

    public static ObjectNode list(boolean includeSource) {
        return list().put(INCLUDE_SOURCE, includeSource);
    }

    public static ObjectNode listFor(String project) {
        return list().put(RequestEncoder.PROJECT, project);
    }

    public static ObjectNode listFor(String project, boolean includeSource) {
        return listFor(project).put(INCLUDE_SOURCE, includeSource);
    }
}
