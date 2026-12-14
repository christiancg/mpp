package io.github.christiancg.mpp.client.resources;

import io.github.christiancg.mpp.client.internal.ClientContext;
import io.github.christiancg.mpp.client.internal.Descriptors;
import io.github.christiancg.mpp.client.internal.ResourceRequestEncoder;
import io.github.christiancg.mpp.client.internal.ResponseDecoder;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.node.ObjectNode;

public final class Resources {
    private final ClientContext context;
    private final String project;

    public Resources(ClientContext context, String project) {
        this.context = context;
        this.project = project;
    }

    public ResourceSaved save(ResourceDefinition resource) {
        final var reply = context.channel().send(Operation.SAVE_RESOURCE,
                ResourceRequestEncoder.save(context.json(), project, Objects.requireNonNull(resource, "resource")));
        return new ResourceSaved(reply.path("version").asLong(0));
    }

    public void delete(String name) {
        context.channel().send(Operation.DELETE_RESOURCE, ResourceRequestEncoder.delete(project, name));
    }

    public List<ResourceInfo> list() {
        return resources(ResourceRequestEncoder.list(project));
    }

    public List<ResourceInfo> list(boolean includeValues) {
        return resources(ResourceRequestEncoder.list(project, includeValues));
    }

    public List<ResourceInfo> list(List<String> names, boolean includeValues) {
        return resources(ResourceRequestEncoder.list(project, List.copyOf(Objects.requireNonNull(names, "names")),
                includeValues));
    }

    private List<ResourceInfo> resources(ObjectNode request) {
        final var reply = context.channel().send(Operation.LIST_RESOURCES, request);
        return ResponseDecoder.documents(reply, "resources").stream().map(Descriptors::resource).toList();
    }
}
