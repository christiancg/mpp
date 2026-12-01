package org.ccg.mpp.client.mcp;

public final class McpError extends RuntimeException {
    private final int code;

    private McpError(int code, String message) {
        super(message);
        this.code = code;
    }

    public static McpError invalidParams(String message) {
        return new McpError(JsonRpc.INVALID_PARAMS, message);
    }

    public static McpError methodNotFound(String method) {
        return new McpError(JsonRpc.METHOD_NOT_FOUND, "Method not found: " + method);
    }

    public static McpError resourceNotFound(String uri) {
        return new McpError(JsonRpc.RESOURCE_NOT_FOUND, "Resource not found: " + uri);
    }

    public int code() {
        return code;
    }
}
