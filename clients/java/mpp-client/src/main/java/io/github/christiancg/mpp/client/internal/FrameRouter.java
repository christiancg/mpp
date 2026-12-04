package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.protocol.ErrorCode;
import io.github.christiancg.mpp.client.protocol.Operation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class FrameRouter {
    public static final String LISTEN_ENDED_CODE = "410-1";

    public enum Route {
        RESPONSE, PUSH, SERVER_CLOSE
    }

    private FrameRouter() {
    }

    public static Route route(ObjectNode frame, boolean awaitingClose) {
        final var type = text(frame.get("type"));
        if (Operation.LISTEN.name().equals(type) && isPush(frame)) {
            return Route.PUSH;
        }
        if (Operation.DEBUG_ATTACH.name().equals(type) && isDebugPush(frame)) {
            return Route.PUSH;
        }
        if (Operation.CLOSE_CONNECTION.name().equals(type) && !awaitingClose) {
            return Route.SERVER_CLOSE;
        }
        return Route.RESPONSE;
    }

    public static boolean isListenEnd(ObjectNode frame) {
        return LISTEN_ENDED_CODE.equals(text(frame.get("errorCode")));
    }

    public static boolean isDebugEnd(ObjectNode frame) {
        return ErrorCode.DEBUG_SESSION_ENDED.code().equals(text(frame.get("errorCode")));
    }

    private static boolean isPush(ObjectNode frame) {
        return flag(frame, "isUpdate") || isListenEnd(frame);
    }

    private static boolean isDebugPush(ObjectNode frame) {
        return flag(frame, "isEvent") || isDebugEnd(frame);
    }

    private static boolean flag(ObjectNode frame, String field) {
        final var value = frame.get(field);
        return value != null && value.isBoolean() && value.booleanValue();
    }

    private static String text(JsonNode node) {
        return node == null || !node.isString() ? null : node.stringValue();
    }
}
