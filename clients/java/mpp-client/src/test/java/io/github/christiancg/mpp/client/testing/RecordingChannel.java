package io.github.christiancg.mpp.client.testing;

import io.github.christiancg.mpp.client.internal.RequestChannel;
import io.github.christiancg.mpp.client.internal.ResponseDecoder;
import io.github.christiancg.mpp.client.protocol.Operation;
import io.github.christiancg.mpp.testsupport.FakeServer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import tools.jackson.databind.node.ObjectNode;

public final class RecordingChannel implements RequestChannel {
    private final List<ObjectNode> requests = new ArrayList<>();
    private Function<ObjectNode, ObjectNode> replies = FakeServer::ok;

    public void replyWith(Function<ObjectNode, ObjectNode> replies) {
        this.replies = replies;
    }

    @Override
    public ObjectNode send(Operation operation, ObjectNode request) {
        requests.add(request.deepCopy());
        return ResponseDecoder.check(replies.apply(request));
    }

    public List<ObjectNode> requests() {
        return requests;
    }

    public ObjectNode last() {
        if (requests.isEmpty()) {
            throw new AssertionError("no request was sent");
        }
        return requests.get(requests.size() - 1);
    }

    public ObjectNode lastOfType(String type) {
        for (int index = requests.size() - 1; index >= 0; index--) {
            if (type.equals(requests.get(index).path("type").asString())) {
                return requests.get(index);
            }
        }
        throw new AssertionError("no " + type + " request was sent");
    }
}
