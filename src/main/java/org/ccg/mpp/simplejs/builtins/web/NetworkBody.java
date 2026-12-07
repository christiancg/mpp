package org.ccg.mpp.simplejs.builtins.web;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Arrays;
import org.ccg.mpp.simplejs.host.FetchStream;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class NetworkBody {
    static final String TOO_LARGE = "fetch response exceeds maximum size";
    private static final int CHUNK = 64 * 1024;
    private static final Read UNFINISHED = new Read(-1, null, false, new IOException("the body read did not finish"));

    private final WebApis web;
    private final FetchStream source;
    private final InputStream input;
    private final long deadlineNanos;
    private final AbortSignalState signal;
    private final Runnable onAbort;
    private final AutoCloseable runEnd;
    private final long fullReadCap;
    private long cap = -1;
    private long total;
    private boolean closed;

    private record Read(int length, byte[] bytes, boolean timedOut, Exception failure) {
    }

    NetworkBody(WebApis web, FetchStream source, long deadlineNanos, long fullReadCap, AbortSignalState signal) {
        this.web = web;
        this.source = source;
        this.input = source.body();
        this.deadlineNanos = deadlineNanos;
        this.fullReadCap = fullReadCap;
        this.signal = signal;
        this.onAbort = this::close;
        this.runEnd = () -> source.onClose().run();
        if (signal != null) {
            signal.onAbort(onAbort);
        }
        if (!web.getRunResources().register(runEnd)) {
            close();
        }
    }

    JsNativeFunction pullFunction() {
        return new JsNativeFunction("pull", (_, _) -> pull());
    }

    JsNativeFunction cancelFunction() {
        return new JsNativeFunction("cancel", (_, _) -> {
            close();
            return JsUndefined.getInstance();
        });
    }

    void capForFullRead() {
        cap = fullReadCap;
    }

    private JsValue pull() {
        final var promise = new JsPromise(web.getEventLoop());
        if (closed) {
            settleClosed(promise);
            return promise;
        }
        final var eventLoop = web.getEventLoop();
        eventLoop.beginAsyncJob();
        Thread.ofVirtual().start(() -> {
            Read read = UNFINISHED;
            try {
                read = readWithTimeout();
            } finally {
                final var outcome = read;
                eventLoop.completeAsyncJob(() -> settle(promise, outcome));
            }
        });
        return promise;
    }

    private Read readWithTimeout() {
        final var chunk = new byte[CHUNK];
        final var result = new Read[1];
        final var reader = Thread.ofVirtual().start(() -> {
            try {
                result[0] = new Read(input.read(chunk), chunk, false, null);
            } catch (IOException | RuntimeException failure) {
                result[0] = new Read(-1, null, false, failure);
            }
        });
        try {
            if (deadlineNanos < 0) {
                reader.join();
            } else {
                reader.join(Duration.ofNanos(Math.max(1, deadlineNanos - System.nanoTime())));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (reader.isAlive()) {
            source.onClose().run();
            return new Read(-1, null, true, null);
        }
        final var read = result[0] == null ? UNFINISHED : result[0];
        if (read.failure() != null && deadlineNanos >= 0 && System.nanoTime() >= deadlineNanos) {
            return new Read(-1, null, true, null);
        }
        return read;
    }

    private void settle(JsPromise promise, Read read) {
        if (signal != null && signal.isAborted()) {
            close();
            promise.reject(signal.getReason());
            return;
        }
        if (read.timedOut() || read.failure() != null) {
            close();
            promise.reject(web.getIntrinsics().makeError("TypeError",
                    read.timedOut() ? "fetch timed out while reading the body" : "fetch: network error"));
            return;
        }
        if (read.length() < 0) {
            close();
            promise.resolve(JsNull.getInstance());
            return;
        }
        total += read.length();
        if (cap >= 0 && total > cap) {
            close();
            promise.reject(web.getIntrinsics().makeError("TypeError", TOO_LARGE));
            return;
        }
        promise.resolve(web.uint8(Arrays.copyOf(read.bytes(), read.length())));
    }

    private void settleClosed(JsPromise promise) {
        if (signal != null && signal.isAborted()) {
            promise.reject(signal.getReason());
        } else {
            promise.resolve(JsNull.getInstance());
        }
    }

    private void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (signal != null) {
            signal.forget(onAbort);
        }
        web.getRunResources().release(runEnd);
        Thread.ofVirtual().start(source.onClose());
    }
}
