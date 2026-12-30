package io.github.christiancg.mpp.client.admin;

import io.github.christiancg.mpp.client.internal.ClientContext;
import io.github.christiancg.mpp.client.internal.Descriptors;
import io.github.christiancg.mpp.client.internal.ResponseDecoder;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.util.List;

public final class ScriptRuns {
    private final ClientContext context;

    ScriptRuns(ClientContext context) {
        this.context = context;
    }

    public List<ScriptRun> list() {
        final var reply = context.channel().send(Operation.LIST_SCRIPT_RUNS, context.scripts().listScriptRuns());
        return ResponseDecoder.documents(reply, "runs").stream().map(Descriptors::scriptRun).toList();
    }

    public boolean cancel(String runId) {
        return context.channel().send(Operation.CANCEL_SCRIPT_RUN, context.scripts().cancelScriptRun(runId))
                .path("cancelled").asBoolean(false);
    }

    public long closeLiveStreams() {
        return context.channel().send(Operation.CLOSE_LIVE_STREAMS, context.scripts().closeLiveStreams())
                .path("closedCount").asLong(0);
    }
}
