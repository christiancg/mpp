package org.ccg.mpp.ops.live;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.conn.SocketReaderThreads;
import org.ccg.mpp.http.OpenEndedBody;
import org.ccg.mpp.listen.ListenOutlet;
import org.ccg.mpp.log.Logger;

public final class LiveStream implements OpenEndedBody, ListenOutlet {
    public static final String WHILE_ENDED = "the stream's while query no longer matches";
    public static final String CLOSED_BY_OPERATOR = "closed by an operator";

    public record Origin(String projectName, String entrypointName, long entrypointVersion, String procedureName,
            long procedureVersion, String definer) {
    }

    public record Limits(long heartbeatMillis, long lifetimeMillis, long maxEventBytes, long retryMillis) {
    }

    private record Pending(String hash, byte[] results) {
    }

    private static final Random JITTER = new Random();
    private final Logger logger = Logger.logFor(LiveStream.class);
    private final Origin origin;
    private final Limits limits;
    private final LiveStreams streams;
    private final Map<UUID, String> eventOf = new ConcurrentHashMap<>();
    private final List<String> eventNames = new ArrayList<>();
    private final Map<String, Pending> pending = new LinkedHashMap<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final AtomicBoolean released = new AtomicBoolean();
    private volatile UUID outletId;
    private volatile UUID whileListenId;
    private volatile String emptyWhileHash;
    private volatile Runnable hangUp = () -> {
    };
    private final AtomicLong writingSinceNanos = new AtomicLong();
    private String endReason;
    private boolean closed;

    LiveStream(Origin origin, Limits limits, LiveStreams streams) {
        this.origin = origin;
        this.limits = limits;
        this.streams = streams;
    }

    public Origin origin() {
        return origin;
    }

    void attach(UUID outlet) {
        outletId = outlet;
    }

    UUID outletId() {
        return outletId;
    }

    void addEvent(String name, UUID listenId) {
        eventOf.put(listenId, name);
        nameEvent(name);
    }

    void nameEvent(String name) {
        eventNames.add(name);
    }

    void guardWith(UUID listenId, String emptyHash) {
        whileListenId = listenId;
        emptyWhileHash = emptyHash;
    }

    void queue(String name, String hash, byte[] results) {
        lock.lock();
        try {
            pending.put(name, new Pending(hash, results));
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean offer(UUID listenId, String hash, byte[] results) {
        if (isClosed()) {
            return false;
        }
        if (listenId.equals(whileListenId)) {
            if (hash.equals(emptyWhileHash)) {
                endAll(WHILE_ENDED);
            }
            return true;
        }
        final var name = eventOf.get(listenId);
        if (name == null) {
            return false;
        }
        if (results.length > limits.maxEventBytes()) {
            logger.warning("Live entrypoint '" + origin.entrypointName() + "' in project '" + origin.projectName()
                    + "' closed a stream: the '" + name + "' result is " + results.length
                    + " bytes, over liveMaxEventBytes");
            close();
            return false;
        }
        queue(name, hash, results);
        return true;
    }

    @Override
    public void end(UUID listenId, String reason) {
        endAll(reason);
    }

    public void closeByOperator() {
        endAll(CLOSED_BY_OPERATOR);
    }

    void endAll(String reason) {
        lock.lock();
        try {
            if (endReason == null) {
                endReason = reason;
            }
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    public void close() {
        lock.lock();
        try {
            closed = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }

    void abort() {
        close();
        hangUp.run();
    }

    boolean isWriting() {
        return writingSinceNanos.get() != 0;
    }

    public void abandon() {
        close();
        release();
    }

    boolean isClosed() {
        lock.lock();
        try {
            return closed;
        } finally {
            lock.unlock();
        }
    }

    boolean stalledLongerThan(long stallNanos) {
        final var since = writingSinceNanos.get();
        return since != 0 && System.nanoTime() - since > stallNanos;
    }

    @Override
    public void writeTo(OutputStream output, InputStream in, Runnable connectionHangUp) throws IOException {
        hangUp = connectionHangUp;
        SocketReaderThreads.start("mpp-live-peer", () -> watchPeer(in));
        try {
            stream(output);
        } finally {
            close();
            release();
        }
    }

    private void watchPeer(InputStream in) {
        try {
            in.transferTo(OutputStream.nullOutputStream());
        } catch (IOException ignored) {
        }
        close();
    }

    private void stream(OutputStream output) throws IOException {
        write(output, LiveEventFormat.retry(limits.retryMillis() + JITTER.nextLong(limits.retryMillis() + 1)));
        final var heartbeatNanos = TimeUnit.MILLISECONDS.toNanos(limits.heartbeatMillis());
        final var endsAtNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.lifetimeMillis());
        var nextBeatNanos = System.nanoTime() + heartbeatNanos;
        while (System.nanoTime() < endsAtNanos) {
            final var batch = await(Math.min(endsAtNanos, nextBeatNanos) - System.nanoTime());
            if (batch == null) {
                return;
            }
            writeEvents(output, batch.events());
            if (batch.endReason() != null) {
                writeEnds(output, batch.endReason());
                return;
            }
            if (System.nanoTime() - nextBeatNanos >= 0) {
                if (batch.events().isEmpty()) {
                    write(output, LiveEventFormat.keepAlive());
                }
                if (!streams.stillCurrent(this)) {
                    return;
                }
                nextBeatNanos = System.nanoTime() + heartbeatNanos;
            }
        }
    }

    private record Batch(Map<String, Pending> events, String endReason) {
    }

    private Batch await(long waitNanos) {
        lock.lock();
        try {
            var left = waitNanos;
            while (!closed && pending.isEmpty() && endReason == null && left > 0) {
                left = changed.awaitNanos(left);
            }
            if (closed) {
                return null;
            }
            final var events = new LinkedHashMap<>(pending);
            pending.clear();
            return new Batch(events, endReason);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            lock.unlock();
        }
    }

    private void writeEvents(OutputStream output, Map<String, Pending> events) throws IOException {
        for (final var event : events.entrySet()) {
            write(output, LiveEventFormat.event(event.getKey(), event.getValue().hash(), event.getValue().results()));
        }
    }

    private void writeEnds(OutputStream output, String reason) throws IOException {
        for (final var name : eventNames) {
            write(output, LiveEventFormat.end(name, reason));
        }
    }

    private void write(OutputStream output, byte[] bytes) throws IOException {
        writingSinceNanos.set(System.nanoTime());
        try {
            output.write(bytes);
            output.flush();
        } finally {
            writingSinceNanos.set(0);
        }
    }

    private void release() {
        if (released.compareAndSet(false, true)) {
            streams.release(this);
        }
    }
}
