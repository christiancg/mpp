package org.ccg.mpp.client.mcp;

import java.util.List;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

final class McpInitialize {
    static final List<String> SUPPORTED_VERSIONS = List.of("2025-11-25", "2025-06-18", "2025-03-26");
    static final String SERVER_NAME = "mpp";
    static final String UNPACKAGED_VERSION = "dev";
    private static final String PROTOCOL_VERSION = "protocolVersion";

    private McpInitialize() {
    }

    static JsonObject result(JsonObject params, ClientOptions options) {
        final var result = new JsonObject();
        result.add(PROTOCOL_VERSION, new JsonString(negotiated(params)));
        result.add("capabilities", capabilities());
        final var serverInfo = new JsonObject();
        serverInfo.add("name", new JsonString(SERVER_NAME));
        serverInfo.add("version", new JsonString(version()));
        result.add("serverInfo", serverInfo);
        result.add("instructions", new JsonString(instructions(options)));
        return result;
    }

    static String negotiated(JsonObject params) {
        final var requested = params == null ? null : params.get(PROTOCOL_VERSION);
        if (requested != null && requested.isJsonString()
                && SUPPORTED_VERSIONS.contains(requested.asJsonString().getValue())) {
            return requested.asJsonString().getValue();
        }
        return SUPPORTED_VERSIONS.getFirst();
    }

    static String version() {
        final var packaged = McpInitialize.class.getPackage().getImplementationVersion();
        return packaged == null ? UNPACKAGED_VERSION : packaged;
    }

    static String instructions(ClientOptions options) {
        return "You are connected to the MPP server at " + options.host() + ":" + options.port() + " as the user '"
                + options.user() + "'. Every tool except the local ones runs one MPP operation as that user, and the"
                + " server checks the user's grants on each call, so a FORBIDDEN result means a missing grant, not a"
                + " bug. Field details are in the mpp://protocol/<heading> resources, scripting in mpp://simplejs/...,"
                + " project files in mpp://files/.... A new app usually goes create_project, create_collection,"
                + " save_schema, create_index, save_procedure, save_entrypoint, upload_directory, save_static_mount."
                + " Entrypoints and static mounts answer at http(s)://<host>:<port>/<project>, with the port and TLS"
                + " flag in server_info's http field (absent when the HTTP listener is off). Anyone who can reach"
                + " that port can call them; check them with http_request. A page that must update as data changes"
                + " uses a live entrypoint (save_entrypoint with live: true, see mpp://protocol/live-entrypoints)"
                + " instead of polling. Local paths are confined to the session's local root (see session_info).";
    }

    private static JsonObject capabilities() {
        final var tools = new JsonObject();
        tools.add("listChanged", JsonBoolean.FALSE);
        final var resources = new JsonObject();
        resources.add("listChanged", JsonBoolean.FALSE);
        final var capabilities = new JsonObject();
        capabilities.add("tools", tools);
        capabilities.add("resources", resources);
        return capabilities;
    }
}
