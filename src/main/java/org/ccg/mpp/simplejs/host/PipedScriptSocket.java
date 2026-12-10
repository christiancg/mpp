package org.ccg.mpp.simplejs.host;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

public final class PipedScriptSocket implements ScriptSocket {
    private static final int CAPACITY = 64 * 1024;
    private static final String CLOSED = "connection closed";

    private final Pipe incoming;
    private final Pipe outgoing;
    private final long readTimeoutMillis;
    private volatile boolean tls;

    private PipedScriptSocket(Pipe incoming, Pipe outgoing, long readTimeoutMillis) {
        this.incoming = incoming;
        this.outgoing = outgoing;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    public static Pair open(long readTimeoutMillis) {
        final var toPeer = new Pipe();
        final var toClient = new Pipe();
        return new Pair(new PipedScriptSocket(toClient, toPeer, readTimeoutMillis),
                new PipedScriptSocket(toPeer, toClient, readTimeoutMillis));
    }

    public record Pair(PipedScriptSocket client, PipedScriptSocket peer) implements AutoCloseable {
        @Override
        public void close() {
            client.close();
            peer.close();
        }

        public void startTls(TlsSettings settings) {
            client.startTls(settings);
            peer.startTls(settings);
        }
    }

    @Override
    public int read(byte[] into, int length) {
        return incoming.read(into, length, readTimeoutMillis);
    }

    @Override
    public void write(byte[] bytes) {
        outgoing.write(bytes);
    }

    @Override
    public void startTls(TlsSettings settings) {
        tls = true;
    }

    @Override
    public boolean tls() {
        return tls;
    }

    @Override
    public void close() {
        outgoing.closeWriter();
        incoming.closeReader();
    }

    private static final class Pipe {
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition readable = lock.newCondition();
        private final Condition writable = lock.newCondition();
        private final byte[] buffer = new byte[CAPACITY];
        private int head;
        private int size;
        private boolean writerClosed;
        private boolean readerClosed;

        int read(byte[] into, int length, long timeoutMillis) {
            lock.lock();
            try {
                var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
                while (size == 0 && !writerClosed && !readerClosed) {
                    if (timeoutMillis <= 0) {
                        readable.await();
                    } else if (remaining <= 0) {
                        throw new ScriptSocketException(ScriptSocketException.Kind.TIMED_OUT, "read timed out");
                    } else {
                        remaining = readable.awaitNanos(remaining);
                    }
                }
                if (readerClosed) {
                    throw new ScriptSocketException(ScriptSocketException.Kind.CLOSED, CLOSED);
                }
                if (size == 0) {
                    return -1;
                }
                final var count = Math.min(length, size);
                for (var index = 0; index < count; index++) {
                    into[index] = buffer[(head + index) % CAPACITY];
                }
                head = (head + count) % CAPACITY;
                size -= count;
                writable.signalAll();
                return count;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new ScriptSocketException(ScriptSocketException.Kind.FAILED, "read interrupted");
            } finally {
                lock.unlock();
            }
        }

        void write(byte[] bytes) {
            lock.lock();
            try {
                var offset = 0;
                while (offset < bytes.length) {
                    while (size == CAPACITY && !readerClosed && !writerClosed) {
                        writable.await();
                    }
                    if (readerClosed || writerClosed) {
                        throw new ScriptSocketException(ScriptSocketException.Kind.CLOSED, CLOSED);
                    }
                    final var count = Math.min(bytes.length - offset, CAPACITY - size);
                    for (var index = 0; index < count; index++) {
                        buffer[(head + size + index) % CAPACITY] = bytes[offset + index];
                    }
                    size += count;
                    offset += count;
                    readable.signalAll();
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new ScriptSocketException(ScriptSocketException.Kind.FAILED, "write interrupted");
            } finally {
                lock.unlock();
            }
        }

        void closeWriter() {
            lock.lock();
            try {
                writerClosed = true;
                readable.signalAll();
                writable.signalAll();
            } finally {
                lock.unlock();
            }
        }

        void closeReader() {
            lock.lock();
            try {
                readerClosed = true;
                readable.signalAll();
                writable.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }
}
