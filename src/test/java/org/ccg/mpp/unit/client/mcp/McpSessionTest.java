package org.ccg.mpp.unit.client.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.ReplyHeader;
import org.ccg.mpp.client.mcp.ConnectionFactory;
import org.ccg.mpp.client.mcp.McpSession;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class McpSessionTest {
    private static final EJson eJson = IocContainer.get(EJson.class);
    private FakeLineServer server;
    private ClientOptions options;
    private final List<String> reopenedWith = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeLineServer();
        options = ClientOptions.parse(new String[]{"--mcp", "--port", String.valueOf(server.port()), "--user", "alice"},
                Map.of());
    }

    @AfterEach
    void tearDown() throws IOException {
        server.close();
    }

    private Connection connect() {
        try {
            return server.connect();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ConnectionFactory recordingFactory() {
        return password -> {
            reopenedWith.add(password);
            return connect();
        };
    }

    private McpSession session() {
        return new McpSession(options, "pw", connect(), recordingFactory());
    }

    private static JsonObject request(String json) {
        return eJson.fromJson(json, JsonObject.class);
    }

    private static JsonObject typed(String type) {
        return request("{\"type\":\"" + type + "\"}");
    }

    private long savesSent() {
        return server.types().stream().filter("SAVE"::equals).count();
    }

    private boolean adminDetected() {
        try (var session = session()) {
            return session.isAdmin();
        }
    }

    @Test
    public void test_retryable_code_is_retried_by_connection() {
        final var retryable = Globals.RETRYABLE_ERROR_CODES.iterator().next();
        server.reply("SAVE", FakeLineServer.error("SAVE", "ERROR", retryable), FakeLineServer.ok("SAVE"));
        try (var session = session()) {
            assertTrue(ReplyHeader.of(session.sendRaw(typed("SAVE"))).isOk());
        }
        assertEquals(2, savesSent());
    }

    @Test
    public void test_503_3_is_not_resent() {
        server.reply("SAVE", FakeLineServer.error("SAVE", "ERROR", "503-3"));
        try (var session = session()) {
            assertEquals("503-3", ReplyHeader.of(session.sendRaw(typed("SAVE"))).errorCode());
        }
        assertEquals(1, savesSent());
    }

    @Test
    public void test_broken_connection_reports_unknown_outcome_and_does_not_resend() {
        try (var session = session()) {
            server.reply("SAVE", FakeLineServer.HANG_UP);
            final var failure = assertThrows(ClientException.class, () -> session.sendRaw(typed("SAVE")));
            assertTrue(failure.getMessage().contains("outcome is unknown"));
            assertEquals(1, savesSent());
            assertTrue(reopenedWith.isEmpty());
        }
    }

    @Test
    public void test_next_call_reconnects_and_reauthenticates() {
        try (var session = new McpSession(options, "pw", connect(), McpSession.reconnecting(options))) {
            server.reply("SAVE", FakeLineServer.HANG_UP);
            assertThrows(ClientException.class, () -> session.sendRaw(typed("SAVE")));
            server.reply("SAVE", FakeLineServer.ok("SAVE"));
            assertTrue(ReplyHeader.of(session.sendRaw(typed("SAVE"))).isOk());
            final var authentications = server.requests().stream()
                    .filter(sent -> "AUTHENTICATE".equals(Connection.stringOf(sent, "type"))).toList();
            assertEquals(1, authentications.size());
            assertEquals("alice", Connection.stringOf(authentications.getFirst(), "username"));
            assertEquals("pw", Connection.stringOf(authentications.getFirst(), "password"));
        }
        assertEquals("CLOSE_CONNECTION", server.types().getLast());
    }

    @Test
    public void test_refused_reconnect_closes_and_reports() {
        try (var session = new McpSession(options, "pw", connect(), McpSession.reconnecting(options))) {
            server.reply("SAVE", FakeLineServer.HANG_UP);
            assertThrows(ClientException.class, () -> session.sendRaw(typed("SAVE")));
            server.reply("AUTHENTICATE", FakeLineServer.error("AUTHENTICATE", "ERROR", "401-3"));
            final var failure = assertThrows(ClientException.class, () -> session.sendRaw(typed("SAVE")));
            assertEquals(ClientException.UNREACHABLE, failure.exitCode());
        }
    }

    @Test
    public void test_open_transaction_lost_on_reconnect_is_reported_and_not_sent() {
        try (var session = session()) {
            session.sendRaw(typed("START_TRANSACTION"));
            assertTrue(session.transactionOpen());
            server.reply("SAVE", FakeLineServer.HANG_UP);
            assertThrows(ClientException.class, () -> session.sendRaw(typed("SAVE")));
            assertFalse(session.transactionOpen());
            server.reply("SAVE", FakeLineServer.ok("SAVE"));
            final var lost = assertThrows(ClientException.class, () -> session.sendRaw(typed("SAVE")));
            assertTrue(lost.getMessage().contains("rolled it back"));
            assertEquals(1, savesSent());
            assertTrue(ReplyHeader.of(session.sendRaw(typed("SAVE"))).isOk());
            assertEquals(List.of("pw"), reopenedWith);
        }
    }

    @Test
    public void test_transaction_state_follows_replies() {
        try (var session = session()) {
            session.sendRaw(typed("START_TRANSACTION"));
            session.sendRaw(typed("COMMIT_TRANSACTION"));
            assertFalse(session.transactionOpen());
            session.sendRaw(typed("START_TRANSACTION"));
            session.sendRaw(typed("ROLLBACK_TRANSACTION"));
            assertFalse(session.transactionOpen());
            for (final var ending : List.of("409-9", "409-16", "408-5")) {
                session.sendRaw(typed("START_TRANSACTION"));
                server.reply("SAVE", FakeLineServer.error("SAVE", "ERROR", ending));
                session.sendRaw(typed("SAVE"));
                assertFalse(session.transactionOpen(), ending);
            }
            session.sendRaw(typed("START_TRANSACTION"));
            server.reply("SAVE", FakeLineServer.error("SAVE", "ERROR", "400-26"));
            session.sendRaw(typed("SAVE"));
            assertTrue(session.transactionOpen());
            server.reply("SAVE", "not json");
            session.sendRaw(typed("SAVE"));
            assertTrue(session.transactionOpen());
            server.reply("COMMIT_TRANSACTION", FakeLineServer.error("COMMIT_TRANSACTION", "ERROR", "500-33"));
            session.sendRaw(typed("COMMIT_TRANSACTION"));
            assertTrue(session.transactionOpen());
            server.reply("COMMIT_TRANSACTION", FakeLineServer.error("COMMIT_TRANSACTION", "FORBIDDEN", "403-1"));
            session.sendRaw(typed("COMMIT_TRANSACTION"));
            assertFalse(session.transactionOpen());
        }
    }

    @Test
    public void test_own_password_change_is_used_on_reconnect() {
        try (var session = session()) {
            session.sendRaw(request("{\"type\":\"SET_PASSWORD\",\"username\":\"bob\",\"newPassword\":\"other-pass\"}"));
            session.sendRaw(
                    request("{\"type\":\"SET_PASSWORD\",\"username\":\"alice\",\"newPassword\":\"fresh-pass\"}"));
            server.reply("SET_PASSWORD", FakeLineServer.error("SET_PASSWORD", "ERROR", "400-6"));
            session.sendRaw(request("{\"type\":\"SET_PASSWORD\",\"username\":\"alice\",\"newPassword\":\"refused\"}"));
            server.reply("SAVE", FakeLineServer.HANG_UP);
            assertThrows(ClientException.class, () -> session.sendRaw(typed("SAVE")));
            server.reply("SAVE", FakeLineServer.ok("SAVE"));
            session.sendRaw(typed("SAVE"));
            assertEquals(List.of("fresh-pass"), reopenedWith);
        }
    }

    @Test
    public void test_admin_detected_from_server_info_node() {
        assertFalse(adminDetected());
        server.reply("SERVER_INFO", McpHarness.ADMIN_SERVER_INFO);
        assertTrue(adminDetected());
        server.reply("SERVER_INFO", FakeLineServer.ok("SERVER_INFO", "\"server\":\"READY\""));
        assertFalse(adminDetected());
        server.reply("SERVER_INFO", FakeLineServer.HANG_UP);
        assertFalse(adminDetected());
    }

    @Test
    public void test_close_leaves_the_initial_connection_to_its_owner() {
        try (var initial = connect()) {
            try (var session = new McpSession(options, "pw", initial, recordingFactory())) {
                assertFalse(session.isAdmin());
            }
            assertFalse(server.types().contains("CLOSE_CONNECTION"));
        }
        assertTrue(server.types().contains("CLOSE_CONNECTION"));
    }
}
