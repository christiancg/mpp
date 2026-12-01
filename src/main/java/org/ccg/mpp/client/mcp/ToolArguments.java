package org.ccg.mpp.client.mcp;

import org.ccg.mpp.ejson.elements.JsonObject;

final class ToolArguments {
    private ToolArguments() {
    }

    static String string(JsonObject arguments, String name) {
        final var value = arguments.get(name);
        if (value == null || !value.isJsonString()) {
            throw McpError.invalidParams("'" + name + "' must be a string");
        }
        return value.asJsonString().getValue();
    }

    static boolean flag(JsonObject arguments, String name) {
        final var value = arguments.get(name);
        if (value == null || value.isJsonNull()) {
            return false;
        }
        if (!value.isJsonBoolean()) {
            throw McpError.invalidParams("'" + name + "' must be a boolean");
        }
        return value.asJsonBoolean().getValue();
    }
}
