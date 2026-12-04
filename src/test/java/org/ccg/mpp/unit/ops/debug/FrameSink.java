package org.ccg.mpp.unit.ops.debug;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;

final class FrameSink {
    private static final EJson EJSON = IocContainer.get(EJson.class);
    private static final long WAIT_SECONDS = 15;

    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private final LinkedBlockingQueue<JsonObject> frames = new LinkedBlockingQueue<>();

    OutputStream output() {
        return new OutputStream() {
            @Override
            public void write(int b) {
                accept(b);
            }
        };
    }

    private synchronized void accept(int b) {
        if (b == '\n') {
            frames.add(EJSON.fromJson(pending.toString(StandardCharsets.UTF_8), JsonObject.class));
            pending.reset();
        } else {
            pending.write(b);
        }
    }

    JsonObject next(Predicate<JsonObject> wanted) throws InterruptedException {
        final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < deadline) {
            final var frame = frames.poll(100, TimeUnit.MILLISECONDS);
            if (frame != null && wanted.test(frame)) {
                return frame;
            }
        }
        return null;
    }

    JsonObject nextEvent(String event) throws InterruptedException {
        return next(frame -> frame.has("event") && event.equals(frame.get("event").asJsonString().getValue()));
    }

    JsonObject pollBriefly() throws InterruptedException {
        return frames.poll(200, TimeUnit.MILLISECONDS);
    }
}
