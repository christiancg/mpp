package io.github.christiancg.mpp.client.shared;

import io.github.christiancg.mpp.client.internal.ClientContext;
import io.github.christiancg.mpp.client.internal.Descriptors;
import io.github.christiancg.mpp.client.internal.ResponseDecoder;
import io.github.christiancg.mpp.client.internal.SharedModuleRequestEncoder;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.util.List;
import tools.jackson.databind.node.ObjectNode;

public final class SharedModules {
    private final ClientContext context;

    public SharedModules(ClientContext context) {
        this.context = context;
    }

    public SharedModuleSaved save(SharedModuleDefinition module) {
        final var reply = context.channel().send(Operation.SAVE_SHARED_MODULE, SharedModuleRequestEncoder.save(module));
        return new SharedModuleSaved(reply.path("version").asLong(0));
    }

    public void delete(String name) {
        context.channel().send(Operation.DELETE_SHARED_MODULE, SharedModuleRequestEncoder.delete(name));
    }

    public List<SharedModuleInfo> list() {
        return modules(SharedModuleRequestEncoder.list());
    }

    public List<SharedModuleInfo> list(boolean includeSource) {
        return modules(SharedModuleRequestEncoder.list(includeSource));
    }

    public List<SharedModuleInfo> listFor(String project) {
        return modules(SharedModuleRequestEncoder.listFor(project));
    }

    public List<SharedModuleInfo> listFor(String project, boolean includeSource) {
        return modules(SharedModuleRequestEncoder.listFor(project, includeSource));
    }

    private List<SharedModuleInfo> modules(ObjectNode request) {
        final var reply = context.channel().send(Operation.LIST_SHARED_MODULES, request);
        return ResponseDecoder.documents(reply, "sharedModules").stream().map(Descriptors::sharedModule).toList();
    }
}
