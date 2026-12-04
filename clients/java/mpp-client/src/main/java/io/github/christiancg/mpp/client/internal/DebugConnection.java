package io.github.christiancg.mpp.client.internal;

import io.github.christiancg.mpp.client.debug.DebugListener;
import io.github.christiancg.mpp.client.error.DebugSessionEndedException;
import io.github.christiancg.mpp.client.error.MppException;
import io.github.christiancg.mpp.client.protocol.Operation;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import tools.jackson.databind.node.ObjectNode;

final class DebugConnection implements RequestChannel {
    private static final AtomicInteger DISPATCHER_IDS = new AtomicInteger();

    private final WireConnection connection;
    private final Duration requestTimeout;
    private final DebugListener listener;
    private final ExecutorService dispatcher;
    private volatile boolean closing;

    DebugConnection(WireConnection connection, Duration requestTimeout, DebugListener listener,
            Consumer<DebugConnection> onGone) {
        this.connection = connection;
        this.requestTimeout = requestTimeout;
        this.listener = listener;
        this.dispatcher = Executors.newSingleThreadExecutor(runnable -> {
            final var thread = new Thread(runnable, "mpp-debug-" + DISPATCHER_IDS.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        connection.onPush(frame -> dispatch(() -> deliver(frame)));
        connection.onClose(cause -> {
            dispatch(() -> lost(cause));
            onGone.accept(this);
        });
    }

    @Override
    public ObjectNode send(Operation operation, ObjectNode request) {
        return ResponseDecoder.check(connection.request(request, requestTimeout));
    }

    boolean isOpen() {
        return !closing && connection.isOpen();
    }

    void close() {
        closing = true;
        connection.closeGracefully(requestTimeout);
        dispatcher.shutdown();
    }

    private void dispatch(Runnable task) {
        try {
            dispatcher.execute(task);
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void deliver(ObjectNode frame) {
        if (FrameRouter.isDebugEnd(frame)) {
            closing = true;
            notify(() -> listener.onEnded((DebugSessionEndedException) ResponseDecoder.raise(frame)));
            connection.close();
        } else {
            notify(() -> listener.onEvent(DebugReplies.event(frame)));
        }
    }

    private void lost(MppException cause) {
        if (!closing) {
            closing = true;
            failed(cause);
        }
        dispatcher.shutdown();
    }

    private void notify(Runnable callback) {
        try {
            callback.run();
        } catch (RuntimeException e) {
            failed(e);
        }
    }

    private void failed(Throwable error) {
        try {
            listener.onError(error);
        } catch (RuntimeException ignored) {
        }
    }
}
