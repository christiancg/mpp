package org.ccg.mpp.unit.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.Push;
import org.ccg.mpp.unit.client.support.FakeFileTree;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class PushTriggerTimeoutTest {
    @TempDir
    Path mirror;
    private FakeLineServer server;

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        new FakeFileTree().serveOn(server);
        server.reply("LIST_PROJECTS", FakeLineServer.ok("LIST_PROJECTS", "\"projects\":[\"shop\"]"));
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private void write(String relative, String content) throws IOException {
        final var file = mirror.resolve(relative);
        Files.createDirectories(Objects.requireNonNull(file.getParent()));
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    @Test
    public void test_a_trigger_timeout_is_pushed() throws IOException {
        write("procedures/notify.js", "export default 1;");
        write("collections/orders/triggers/notify.json",
                "{\"procedureName\":\"notify\",\"events\":[\"CREATED\"],\"timeoutMs\":15000}");
        try (var connection = server.connect()) {
            assertEquals(0, new Push(connection, new ClientOptions.PushOptions(mirror.toString(), "shop", false),
                    new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)).run());
        }
        final var trigger = server.requests().stream()
                .filter(request -> "SAVE_TRIGGER".equals(Connection.stringOf(request, "type"))).findFirst()
                .orElseThrow();
        assertEquals(15000L, trigger.get("timeoutMs").asJsonNumber().getValue().longValue());
    }
}
