package org.ccg.mpp.cluster;

import org.ccg.mpp.cluster.msg.ClusterMessage;
import org.ccg.mpp.cluster.msg.ClusterMessageType;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.debug.DebugOperationHelper;
import org.ccg.mpp.ops.debug.DebugSessions;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class DebugPeerHandler {
    private static final DebugSessions debugSessions = IocContainer.get(DebugSessions.class);
    private static final EJson eJson = IocContainer.get(EJson.class);

    private DebugPeerHandler() {
    }

    public static ClusterMessage handle(ClusterMessage request) {
        return switch (request.getType()) {
            case DEBUG_SYNC ->
                ClusterMessages.reply(ClusterMessageType.DEBUG_SYNC_ACK, "Failed to apply a debug session", _ -> {
                    if (!debugSessions.applyMirror(request.getDebugSession())) {
                        throw new IllegalArgumentException("the debug session breaks the debug session limits");
                    }
                });
            case DEBUG_EVENT -> ClusterMessages.reply(ClusterMessageType.DEBUG_EVENT_ACK,
                    "Failed to relay a debug event", response -> response.setDebugSessionKnown(debugSessions
                            .relayFromPeer(request.getDebugSessionId(), request.getForwardBody(), senderOf(request))));
            default -> ClusterMessages.reply(ClusterMessageType.DEBUG_COMMAND_ACK, "Failed to run a debug command",
                    response -> response.setForwardBody(eJson.toJson(command(request))));
        };
    }

    private static OperationResponse command(ClusterMessage request) {
        final var parsed = RequestParser.parseRequest(request.getForwardBody());
        final var validation = RequestValidator.validate(parsed);
        if (!validation.isValid()) {
            return new OperationResponse(parsed.getType(), validation.getErrorMessage(), ErrorCode.INVALID_COMMAND);
        }
        return DebugOperationHelper.processForPeer(parsed, request.getActingUser());
    }

    private static String senderOf(ClusterMessage request) {
        return request.getSender() == null ? null : request.getSender().address().toString();
    }
}
