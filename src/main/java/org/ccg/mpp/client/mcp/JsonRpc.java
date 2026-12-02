package org.ccg.mpp.client.mcp;

import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public final class JsonRpc {
    public static final int PARSE_ERROR = -32_700;
    public static final int INVALID_REQUEST = -32_600;
    public static final int METHOD_NOT_FOUND = -32_601;
    public static final int INVALID_PARAMS = -32_602;
    public static final int INTERNAL_ERROR = -32_603;
    public static final int RESOURCE_NOT_FOUND = -32_002;
    private static final String VERSION = "2.0";

    private JsonRpc() {
    }

    public static JsonObject result(JsonBaseElement id, JsonObject result) {
        final var reply = envelope(id);
        reply.add("result", result);
        return reply;
    }

    public static JsonObject error(JsonBaseElement id, int code, String message) {
        final var error = new JsonObject();
        error.add("code", new JsonNumber(code));
        error.add("message", new JsonString(message));
        final var reply = envelope(id);
        reply.add("error", error);
        return reply;
    }

    private static JsonObject envelope(JsonBaseElement id) {
        final var reply = new JsonObject();
        reply.add("jsonrpc", new JsonString(VERSION));
        reply.add("id", id == null ? JsonNull.INSTANCE : id);
        return reply;
    }
}
