package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.debug.DebugListener;
import io.github.christiancg.mpp.client.debug.DebugOptions;
import io.github.christiancg.mpp.client.debug.DebugSession;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public final class DebugConnections implements DebugAttacher, AutoCloseable {
    private final ConnectionFactory factory;
    private final Duration requestTimeout;
    private final List<DebugConnection> connections = new CopyOnWriteArrayList<>();

    public DebugConnections(ConnectionFactory factory, Duration requestTimeout) {
        this.factory = factory;
        this.requestTimeout = requestTimeout;
    }

    @Override
    public DebugSession attach(String project, DebugOptions options, DebugListener listener) {
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(listener, "listener");
        final var connection = new DebugConnection(factory.open(), requestTimeout, listener, connections::remove);
        connections.add(connection);
        try {
            return DebugChannelSession.attach(connection, project, options, connection::isOpen, connection::close);
        } catch (RuntimeException e) {
            connections.remove(connection);
            connection.close();
            throw e;
        }
    }

    public int openConnections() {
        return (int) connections.stream().filter(DebugConnection::isOpen).count();
    }

    @Override
    public void close() {
        connections.forEach(DebugConnection::close);
        connections.clear();
    }
}
