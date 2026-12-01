package org.ccg.mpp.unit.client.mcp;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.ClientMain;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.unit.client.support.FakeLineServer;

final class McpHarness implements Closeable {
    static final String ADMIN_SERVER_INFO = FakeLineServer.ok("SERVER_INFO",
            "\"server\":{\"state\":\"READY\",\"node\":{\"clusterEnabled\":false}}");
    private static final EJson eJson = IocContainer.get(EJson.class);

    final FakeLineServer server;
    private final List<String> extraArgs = new ArrayList<>();
    private String stdout = "";
    private int exitCode = -1;

    McpHarness() throws IOException {
        server = new FakeLineServer();
    }

    void asAdmin() {
        server.reply("SERVER_INFO", ADMIN_SERVER_INFO);
    }

    McpHarness withArgs(String... args) {
        extraArgs.addAll(List.of(args));
        return this;
    }

    static String request(Object id, String method, String paramsJson) {
        final var idJson = id instanceof String text ? "\"" + text + "\"" : String.valueOf(id);
        final var params = paramsJson == null ? "" : ",\"params\":" + paramsJson;
        return "{\"jsonrpc\":\"2.0\",\"id\":" + idJson + ",\"method\":\"" + method + "\"" + params + "}";
    }

    static String call(int id, String tool, String argumentsJson) {
        return request(id, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + argumentsJson + "}");
    }

    List<JsonObject> run(String... lines) {
        final var args = new ArrayList<>(
                List.of("--mcp", "--port", String.valueOf(server.port()), "--user", "alice", "--password", "pw"));
        args.addAll(extraArgs);
        final var out = new ByteArrayOutputStream();
        final var err = new ByteArrayOutputStream();
        final var input = (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8);
        exitCode = ClientMain.run(args.toArray(String[]::new), Map.of(), new ByteArrayInputStream(input),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        stdout = out.toString(StandardCharsets.UTF_8);
        final var replies = new ArrayList<JsonObject>();
        for (final var line : stdout.split("\n")) {
            if (!line.isEmpty()) {
                replies.add(eJson.fromJson(line, JsonObject.class));
            }
        }
        return replies;
    }

    JsonObject single(String line) {
        final var replies = run(line);
        if (replies.size() != 1) {
            throw new AssertionError("expected one reply, got " + replies);
        }
        return replies.getFirst();
    }

    String stdout() {
        return stdout;
    }

    int exitCode() {
        return exitCode;
    }

    static JsonObject result(JsonObject reply) {
        return reply.get("result").asJsonObject();
    }

    static int errorCode(JsonObject reply) {
        return reply.get("error").asJsonObject().get("code").asJsonNumber().getValue().intValue();
    }

    static String text(JsonObject reply) {
        return result(reply).get("content").asJsonArray().get(0).asJsonObject().get("text").asJsonString().getValue();
    }

    static boolean isError(JsonObject reply) {
        return result(reply).get("isError").asJsonBoolean().getValue();
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
