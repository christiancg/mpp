package org.ccg.mpp.client.mcp;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.Requests;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;

final class HttpRequestTool {
    static final String NAME = "http_request";
    static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "QUERY");
    static final Set<String> MANAGED_HEADERS = Set.of("content-length", "transfer-encoding", "connection");
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    private static final Pattern PATH = Pattern.compile("/[!-~&&[^#]]*");
    private static final Pattern HEADER_VALUE = Pattern.compile("[ -~\t]*");
    private static final String CONTENT_TYPE = "content-type";
    private static final String BODY = "body";
    private static final String BODY_BASE64 = "bodyBase64";
    private static final Set<String> TEXTUAL_TYPES = Set.of("json", "xml", "javascript", "x-www-form-urlencoded", "svg",
            "csv", "yaml");

    private final McpSession session;

    HttpRequestTool(McpSession session) {
        this.session = session;
    }

    JsonObject call(JsonObject arguments) {
        final var request = requestOf(arguments);
        final HttpExchange.Target target;
        try {
            target = target();
        } catch (ClientException e) {
            return ToolResults.failure(e.getMessage());
        }
        final HttpExchange.Response response;
        try {
            response = HttpExchange.send(target, request);
        } catch (IOException | ClientException e) {
            return ToolResults.failure(
                    request.method() + " " + target.baseUrl() + request.target() + " failed: " + e.getMessage());
        }
        return ToolResults.success(ToolResults.truncated(transcript(target, request, response)));
    }

    private HttpExchange.Target target() {
        final var reply = session.run(connection -> connection.send(Requests.serverInfo()));
        final var server = reply.get("server");
        final var http = server == null || !server.isJsonObject() ? null : server.asJsonObject().get("http");
        if (http == null || !http.isJsonObject()) {
            throw new ClientException("the server's HTTP listener is off (httpPort=0) or the server is too old to"
                    + " report it in server_info, so there is nothing to call", ClientException.FAILED);
        }
        final var listener = http.asJsonObject();
        final var options = session.options();
        return new HttpExchange.Target(options.host(), listener.get("port").asJsonNumber().getValue().intValue(),
                listener.get("tlsEnabled").asJsonBoolean().getValue(), options.insecure());
    }

    static HttpExchange.Request requestOf(JsonObject arguments) {
        final var path = ToolArguments.string(arguments, "path");
        if (!PATH.matcher(path).matches()) {
            throw McpError.invalidParams("'path' must start with / and hold only visible ASCII without '#';"
                    + " percent-encode anything else");
        }
        final var method = methodOf(arguments);
        final var headers = headersOf(arguments);
        final var body = bodyOf(arguments, headers);
        if (body.length > 0 && "HEAD".equals(method)) {
            throw McpError.invalidParams("a HEAD request carries no body");
        }
        return new HttpExchange.Request(method, path, headers, body);
    }

    private static String methodOf(JsonObject arguments) {
        final var value = arguments.get("method");
        if (value == null || value.isJsonNull()) {
            return "GET";
        }
        final var method = ToolArguments.string(arguments, "method").toUpperCase(Locale.ROOT);
        if (!METHODS.contains(method)) {
            throw McpError
                    .invalidParams("'method' must be one of " + String.join(", ", METHODS.stream().sorted().toList()));
        }
        return method;
    }

    private static Map<String, String> headersOf(JsonObject arguments) {
        final var headers = new LinkedHashMap<String, String>();
        final var value = arguments.get("headers");
        if (value == null || value.isJsonNull()) {
            return headers;
        }
        if (!value.isJsonObject()) {
            throw McpError.invalidParams("'headers' must be an object of strings");
        }
        for (final var entry : value.asJsonObject().entrySet()) {
            final var name = entry.getKey();
            if (!TOKEN.matcher(name).matches()) {
                throw McpError.invalidParams("'" + name + "' is not a valid header name");
            }
            if (MANAGED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                throw McpError.invalidParams("the tool sets " + name + " itself");
            }
            if (!entry.getValue().isJsonString()
                    || !HEADER_VALUE.matcher(entry.getValue().asJsonString().getValue()).matches()) {
                throw McpError.invalidParams("the header " + name + " must be a string of printable ASCII");
            }
            headers.put(name, entry.getValue().asJsonString().getValue());
        }
        return headers;
    }

    private static byte[] bodyOf(JsonObject arguments, Map<String, String> headers) {
        final var body = arguments.get(BODY);
        final var encoded = arguments.get(BODY_BASE64);
        final var hasBody = body != null && !body.isJsonNull();
        final var hasEncoded = encoded != null && !encoded.isJsonNull();
        if (hasBody && hasEncoded) {
            throw McpError.invalidParams("give 'body' or 'bodyBase64', not both");
        }
        if (hasEncoded) {
            defaultContentType(headers, "application/octet-stream");
            try {
                return Base64.getDecoder().decode(ToolArguments.string(arguments, BODY_BASE64));
            } catch (IllegalArgumentException e) {
                throw McpError.invalidParams("'bodyBase64' is not valid base64: " + e.getMessage());
            }
        }
        if (!hasBody) {
            return new byte[0];
        }
        if (body.isJsonString()) {
            defaultContentType(headers, "text/plain; charset=utf-8");
            return body.asJsonString().getValue().getBytes(StandardCharsets.UTF_8);
        }
        defaultContentType(headers, "application/json");
        return eJson.toJson(body).getBytes(StandardCharsets.UTF_8);
    }

    private static void defaultContentType(Map<String, String> headers, String type) {
        if (headers.keySet().stream().noneMatch(CONTENT_TYPE::equalsIgnoreCase)) {
            headers.put("Content-Type", type);
        }
    }

    static String transcript(HttpExchange.Target target, HttpExchange.Request request, HttpExchange.Response response) {
        final var text = new StringBuilder(512 + response.body().length * 2);
        text.append(request.method()).append(' ').append(target.baseUrl()).append(request.target()).append('\n');
        text.append("HTTP ").append(response.status());
        if (!response.reason().isEmpty()) {
            text.append(' ').append(response.reason());
        }
        text.append('\n');
        for (final var header : response.headers().entrySet()) {
            text.append(header.getKey()).append(": ").append(header.getValue()).append('\n');
        }
        final var body = response.body();
        if (body.length == 0) {
            return text.toString();
        }
        text.append('\n');
        final var decoded = textOf(body, response.header(CONTENT_TYPE));
        if (decoded == null) {
            text.append('[').append(body.length).append(" bytes, base64]\n")
                    .append(Base64.getEncoder().encodeToString(body));
        } else {
            text.append(decoded);
        }
        return text.toString();
    }

    private static String textOf(byte[] body, String contentType) {
        if (contentType != null && !isTextual(contentType.toLowerCase(Locale.ROOT))) {
            return null;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static boolean isTextual(String contentType) {
        return contentType.startsWith("text/") || TEXTUAL_TYPES.stream().anyMatch(contentType::contains);
    }
}
