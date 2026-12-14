package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.protocol.Operation;
import io.github.christiancg.mpp.client.resources.ResourceDefinition;
import java.util.List;
import tools.jackson.databind.node.ObjectNode;

public final class ResourceRequestEncoder {
    private static final String NAME = "name";

    private ResourceRequestEncoder() {
    }

    public static ObjectNode save(Json json, String project, ResourceDefinition resource) {
        final var request = RequestEncoder.of(Operation.SAVE_RESOURCE, project).put(NAME, resource.name()).put("kind",
                resource.kind().wireName());
        resource.value().ifPresent(value -> request.set("value", json.toNode(value)));
        resource.source().ifPresent(source -> request.put("source", source));
        if (resource.idleTimeout().isPresent() || resource.callTimeout().isPresent()
                || resource.maxPendingCalls().isPresent()) {
            final var options = request.putObject("options");
            resource.idleTimeout().ifPresent(timeout -> options.put("idleTimeoutMs", timeout.toMillis()));
            resource.callTimeout().ifPresent(timeout -> options.put("callTimeoutMs", timeout.toMillis()));
            resource.maxPendingCalls().ifPresent(calls -> options.put("maxPendingCalls", calls));
        }
        resource.description().ifPresent(description -> request.put("description", description));
        resource.enabled().ifPresent(enabled -> request.put("enabled", enabled));
        resource.ifVersion().ifPresent(version -> request.put("ifVersion", version));
        return request;
    }

    public static ObjectNode delete(String project, String name) {
        return RequestEncoder.of(Operation.DELETE_RESOURCE, project).put(NAME, name);
    }

    public static ObjectNode list(String project) {
        return RequestEncoder.of(Operation.LIST_RESOURCES, project);
    }

    public static ObjectNode list(String project, boolean includeValues) {
        return list(project).put("includeValues", includeValues);
    }

    public static ObjectNode list(String project, List<String> names, boolean includeValues) {
        final var request = list(project, includeValues);
        final var array = request.putArray("names");
        names.forEach(array::add);
        return request;
    }
}
