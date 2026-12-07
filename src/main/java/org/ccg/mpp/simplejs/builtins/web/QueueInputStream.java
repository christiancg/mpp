package org.ccg.mpp.simplejs.builtins.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.concurrent.LinkedBlockingQueue;

final class QueueInputStream extends InputStream {
    private static final byte[] END = new byte[0];

    private final LinkedBlockingQueue<byte[]> chunks = new LinkedBlockingQueue<>();
    private volatile boolean closed;
    private volatile String failure;
    private byte[] current = new byte[0];
    private int offset;

    boolean offer(byte[] chunk) {
        if (closed) {
            return false;
        }
        chunks.add(chunk);
        return true;
    }

    void finish() {
        chunks.add(END);
    }

    void fail() {
        failure = "the request body stream errored";
        chunks.add(END);
    }

    @Override
    public int read() throws IOException {
        final var single = new byte[1];
        final var read = read(single, 0, 1);
        return read < 0 ? -1 : single[0] & 0xFF;
    }

    @Override
    @SuppressWarnings("NullableProblems")
    public int read(byte[] buffer, int off, int len) throws IOException {
        if (len == 0) {
            return 0;
        }
        while (offset >= current.length) {
            if (current == END) {
                return endOfStream();
            }
            try {
                current = chunks.take();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("the request body upload was interrupted");
            }
            offset = 0;
            if (current == END) {
                return endOfStream();
            }
        }
        final var count = Math.min(len, current.length - offset);
        System.arraycopy(current, offset, buffer, off, count);
        offset += count;
        return count;
    }

    private int endOfStream() throws IOException {
        if (failure != null) {
            throw new IOException(failure);
        }
        return -1;
    }

    @Override
    public void close() {
        closed = true;
        chunks.clear();
    }
}
