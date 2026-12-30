package io.github.christiancg.mpp.client.files;

import io.github.christiancg.mpp.client.internal.ClientContext;
import io.github.christiancg.mpp.client.internal.Descriptors;
import io.github.christiancg.mpp.client.internal.FileRequestEncoder;
import io.github.christiancg.mpp.client.internal.ResponseDecoder;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.util.List;

public final class StaticMounts {
    private final ClientContext context;
    private final String project;

    public StaticMounts(ClientContext context, String project) {
        this.context = context;
        this.project = project;
    }

    public StaticMountSaved save(StaticMountDefinition mount) {
        final var reply = context.channel().send(Operation.SAVE_STATIC_MOUNT,
                FileRequestEncoder.saveStaticMount(project, mount));
        return new StaticMountSaved(reply.path("version").asLong(0));
    }

    public void delete(String name) {
        context.channel().send(Operation.DELETE_STATIC_MOUNT, FileRequestEncoder.deleteStaticMount(project, name));
    }

    public List<StaticMountInfo> list() {
        final var reply = context.channel().send(Operation.LIST_STATIC_MOUNTS,
                FileRequestEncoder.listStaticMounts(project));
        return ResponseDecoder.documents(reply, "staticMounts").stream().map(Descriptors::staticMount).toList();
    }
}
