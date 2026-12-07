package org.ccg.mpp.simplejs.builtins.net;

import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.host.ScriptSocketException;
import org.ccg.mpp.simplejs.internal.EventLoop;

final class NetJobs {
    private NetJobs() {
    }

    static <T> void submit(EventLoop eventLoop, Supplier<T> work, BiConsumer<T, RuntimeException> settle) {
        eventLoop.beginAsyncJob();
        Thread.ofVirtual().start(() -> {
            final var outcome = new Outcome<T>();
            try {
                outcome.value = work.get();
            } catch (RuntimeException failure) {
                outcome.failure = failure;
            } catch (OutOfMemoryError | StackOverflowError error) {
                outcome.failure = new ScriptSocketException(ScriptSocketException.Kind.FAILED, "host error");
            } finally {
                eventLoop.completeAsyncJob(() -> settle.accept(outcome.value, outcome.failure));
            }
        });
    }

    private static final class Outcome<T> {
        private volatile T value;
        private volatile RuntimeException failure;
    }
}
