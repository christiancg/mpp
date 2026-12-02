package org.ccg.mpp.client.mcp;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.ReplyReader;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;

public final class McpServer {
    public static final int MAX_MESSAGE_BYTES = 64 * 1024 * 1024;
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final String METHOD = "method";
    private static final String PARAMS = "params";

    private final McpSession session;
    private final McpToolCatalogue catalogue;
    private final DocSections docs;
    private final LocalFileTools localTools;
    private final HttpRequestTool httpTool;
    private final ReplyReader input;
    private final int maxMessageBytes;
    private final PrintStream out;
    private final PrintStream err;

    McpServer(McpSession session, LocalRoot root, InputStream in, PrintStream out, PrintStream err) {
        this(session, root, in, Math.min(MAX_MESSAGE_BYTES, session.options().maxReplyBytes()), out, err);
    }

    private McpServer(McpSession session, LocalRoot root, InputStream in, int maxMessageBytes, PrintStream out,
            PrintStream err) {
        this.session = session;
        this.catalogue = McpToolCatalogue.load();
        this.docs = DocSections.load();
        this.localTools = new LocalFileTools(session, root);
        this.httpTool = new HttpRequestTool(session);
        this.input = new ReplyReader(in, maxMessageBytes);
        this.maxMessageBytes = maxMessageBytes;
        this.out = out;
        this.err = err;
    }

    public static int serve(ClientOptions options, String password, Connection connection, InputStream in,
            PrintStream out, PrintStream err) {
        try (var session = new McpSession(options, password, connection, McpSession.reconnecting(options))) {
            return new McpServer(session, LocalRoot.of(options.localRoot()), in, out, err).run();
        }
    }

    int run() {
        while (true) {
            final String line;
            try {
                line = input.readLine();
            } catch (ReplyReader.ReplyTooLongException e) {
                write(JsonRpc.error(null, JsonRpc.INVALID_REQUEST,
                        "A message may be at most " + maxMessageBytes + " bytes"));
                continue;
            } catch (IOException e) {
                err.println("cannot read standard input: " + e.getMessage());
                return ClientException.FAILED;
            }
            if (line == null) {
                return ClientException.OK;
            }
            if (!line.isBlank()) {
                final var reply = handle(line);
                if (reply != null) {
                    write(reply);
                }
            }
        }
    }

    JsonObject handle(String line) {
        if (line.strip().startsWith("[")) {
            return JsonRpc.error(null, JsonRpc.INVALID_REQUEST, "Batches are not supported");
        }
        final JsonObject message;
        try {
            message = eJson.fromJson(line, JsonObject.class, Globals.CLIENT_MAX_REPLY_DEPTH);
        } catch (RuntimeException | StackOverflowError e) {
            return JsonRpc.error(null, JsonRpc.PARSE_ERROR, "Parse error");
        }
        final var id = message.get("id");
        final var method = message.get(METHOD);
        if (method == null || !method.isJsonString()) {
            return id == null ? null : JsonRpc.error(id, JsonRpc.INVALID_REQUEST, "A request needs a method");
        }
        if (id == null) {
            return null;
        }
        try {
            return JsonRpc.result(id, dispatch(method.asJsonString().getValue(), paramsOf(message)));
        } catch (McpError e) {
            return JsonRpc.error(id, e.code(), e.getMessage());
        } catch (RuntimeException e) {
            return JsonRpc.error(id, JsonRpc.INTERNAL_ERROR, String.valueOf(e.getMessage()));
        }
    }

    private JsonObject dispatch(String method, JsonObject params) {
        return switch (method) {
            case "initialize" -> McpInitialize.result(params, session.options());
            case "ping" -> new JsonObject();
            case "tools/list" -> toolList();
            case "tools/call" -> callTool(params);
            case "resources/list" -> resourceList();
            case "resources/read" -> readResource(params);
            default -> throw McpError.methodNotFound(method);
        };
    }

    private static JsonObject paramsOf(JsonObject message) {
        final var params = message.get(PARAMS);
        if (params == null || params.isJsonNull()) {
            return new JsonObject();
        }
        if (!params.isJsonObject()) {
            throw McpError.invalidParams("params must be an object");
        }
        return params.asJsonObject();
    }

    private JsonObject toolList() {
        final var tools = new JsonArray();
        for (final var tool : catalogue.visibleTo(session.isAdmin())) {
            tools.add(tool.listing());
        }
        final var result = new JsonObject();
        result.add("tools", tools);
        return result;
    }

    private JsonObject callTool(JsonObject params) {
        final var name = ToolArguments.string(params, "name");
        final var tool = catalogue.byName(name).orElseThrow(() -> McpError.invalidParams("Unknown tool: " + name));
        final var arguments = argumentsOf(params.get("arguments"));
        if (tool.isWire()) {
            return WireToolCall.call(tool, arguments, session);
        }
        return HttpRequestTool.NAME.equals(name) ? httpTool.call(arguments) : localTools.call(name, arguments);
    }

    private static JsonObject argumentsOf(JsonBaseElement arguments) {
        if (arguments == null || arguments.isJsonNull()) {
            return new JsonObject();
        }
        if (!arguments.isJsonObject()) {
            throw McpError.invalidParams("arguments must be an object");
        }
        return arguments.asJsonObject();
    }

    private JsonObject resourceList() {
        final var resources = new JsonArray();
        for (final var section : docs.sections()) {
            final var resource = new JsonObject();
            resource.add("uri", new JsonString(section.uri()));
            resource.add("name", new JsonString(section.name()));
            resource.add("mimeType", new JsonString(DocSections.MIME_TYPE));
            resources.add(resource);
        }
        final var result = new JsonObject();
        result.add("resources", resources);
        return result;
    }

    private JsonObject readResource(JsonObject params) {
        final var uri = ToolArguments.string(params, "uri");
        final var section = docs.read(uri).orElseThrow(() -> McpError.resourceNotFound(uri));
        final var content = new JsonObject();
        content.add("uri", new JsonString(section.uri()));
        content.add("mimeType", new JsonString(DocSections.MIME_TYPE));
        content.add("text", new JsonString(section.text()));
        final var contents = new JsonArray();
        contents.add(content);
        final var result = new JsonObject();
        result.add("contents", contents);
        return result;
    }

    private void write(JsonObject reply) {
        out.writeBytes((eJson.toJson(reply) + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
