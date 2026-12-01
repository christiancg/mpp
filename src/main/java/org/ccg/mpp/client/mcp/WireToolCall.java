package org.ccg.mpp.client.mcp;

import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.Requests;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public final class WireToolCall {
    private WireToolCall() {
    }

    public static JsonObject requestFor(McpTool tool, JsonObject arguments) {
        if (arguments.has(Requests.TYPE)) {
            throw McpError.invalidParams("'" + Requests.TYPE + "' is set by the tool and cannot be an argument");
        }
        final var request = new JsonObject(arguments.size() + 1);
        request.add(Requests.TYPE, new JsonString(tool.operation()));
        for (final var argument : arguments.entrySet()) {
            request.add(argument.getKey(), argument.getValue());
        }
        return request;
    }

    static JsonObject call(McpTool tool, JsonObject arguments, McpSession session) {
        final var request = requestFor(tool, arguments);
        try {
            return ToolResults.fromReply(session.sendRaw(request));
        } catch (ClientException e) {
            return ToolResults.failure(e.getMessage());
        }
    }
}
