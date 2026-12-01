package org.ccg.mpp.client.mcp;

import java.io.Closeable;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.ClientOptions;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.ReplyHeader;
import org.ccg.mpp.client.Requests;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;

public final class McpSession implements Closeable {
    static final Set<String> TRANSACTION_ENDING_CODES = Set.of("409-9", "409-16", "408-5");
    static final String HALF_APPLIED_COMMIT = "500-33";
    private static final EJson eJson = IocContainer.get(EJson.class);

    private final ClientOptions options;
    private final ConnectionFactory factory;
    private final Connection initial;
    private final boolean admin;
    private Connection connection;
    private String password;
    private boolean transactionOpen;
    private boolean transactionLost;

    public McpSession(ClientOptions options, String password, Connection connected, ConnectionFactory factory) {
        this.options = options;
        this.password = password;
        this.initial = connected;
        this.connection = connected;
        this.factory = factory;
        this.admin = detectAdmin(connected);
    }

    public static ConnectionFactory reconnecting(ClientOptions options) {
        return password -> {
            final var opened = Connection.open(options);
            try {
                opened.authenticate(options.user(), password);
                return opened;
            } catch (ClientException e) {
                opened.close();
                throw e;
            }
        };
    }

    public String sendRaw(JsonObject request) {
        final var raw = run(current -> current.sendRawLine(eJson.toJson(request)));
        observe(request, ReplyHeader.of(raw));
        return raw;
    }

    public <T> T run(Function<Connection, T> work) {
        final var current = connected();
        try {
            return work.apply(current);
        } catch (ClientException e) {
            if (!current.isBroken()) {
                throw e;
            }
            drop();
            throw new ClientException("the connection to the server failed while this call ran, so its outcome is"
                    + " unknown (" + e.getMessage() + "); the next call reconnects", ClientException.UNREACHABLE, e);
        }
    }

    public ClientOptions options() {
        return options;
    }

    public boolean isAdmin() {
        return admin;
    }

    public boolean transactionOpen() {
        return transactionOpen;
    }

    @Override
    public void close() {
        if (connection != null && connection != initial) {
            connection.close();
        }
        connection = null;
    }

    private Connection connected() {
        if (connection != null) {
            return connection;
        }
        if (transactionLost) {
            transactionLost = false;
            throw new ClientException("the connection was lost while a transaction was open, and the server rolled it"
                    + " back; start a new transaction", ClientException.FAILED);
        }
        connection = factory.open(password);
        return connection;
    }

    private void drop() {
        connection.close();
        connection = null;
        if (transactionOpen) {
            transactionOpen = false;
            transactionLost = true;
        }
    }

    private void observe(JsonObject request, ReplyHeader header) {
        final var type = Objects.requireNonNullElse(Connection.stringOf(request, Requests.TYPE), "");
        if (header.isOk()) {
            switch (type) {
                case "START_TRANSACTION" -> transactionOpen = true;
                case "COMMIT_TRANSACTION", "ROLLBACK_TRANSACTION" -> transactionOpen = false;
                case "SET_PASSWORD" -> rememberOwnPassword(request);
                default -> {
                }
            }
            return;
        }
        final var code = header.errorCode();
        final var endsTheTransaction = code != null && TRANSACTION_ENDING_CODES.contains(code);
        final var answersTheTransaction = "COMMIT_TRANSACTION".equals(type) || "ROLLBACK_TRANSACTION".equals(type);
        if (endsTheTransaction || answersTheTransaction && !HALF_APPLIED_COMMIT.equals(code)) {
            transactionOpen = false;
        }
    }

    private void rememberOwnPassword(JsonObject request) {
        final var newPassword = Connection.stringOf(request, "newPassword");
        if (options.user().equals(Connection.stringOf(request, "username")) && newPassword != null) {
            password = newPassword;
        }
    }

    private static boolean detectAdmin(Connection connected) {
        try {
            final var reply = connected.send(Requests.serverInfo());
            final var server = reply.get("server");
            if (server == null || !server.isJsonObject()) {
                return false;
            }
            final var node = server.asJsonObject().get("node");
            return node != null && node.isJsonObject();
        } catch (ClientException e) {
            return false;
        }
    }
}
