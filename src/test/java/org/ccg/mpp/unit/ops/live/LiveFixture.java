package org.ccg.mpp.unit.ops.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpRequestHead;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.EntrypointOperationHelper;
import org.ccg.mpp.ops.HttpSiteDispatcher;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.entrypoint.EntrypointRouter;
import org.ccg.mpp.ops.live.LiveStream;
import org.ccg.mpp.ops.live.LiveStreams;
import org.ccg.mpp.ops.middleware.MiddlewareChains;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.InlineProcedure;
import org.ccg.mpp.ops.req.SaveEntrypointRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.SaveEntrypointResponse;
import org.ccg.mpp.test.TestGlobals;

final class LiveFixture {
    static final String DEFINER = "live_definer_admin";
    static final String READER = "live_reader";
    static final String MANAGER = "live_manager";
    static final String BASE = "/" + TestGlobals.PROJECT;
    static final ConfigKey[] KEYS = {ConfigKey.MAX_LIVE_STREAMS, ConfigKey.MAX_LIVE_STREAMS_PER_PROJECT,
            ConfigKey.MAX_LIVE_QUERIES_PER_STREAM, ConfigKey.LIVE_STREAM_LIFETIME_MS,
            ConfigKey.LIVE_HEARTBEAT_INTERVAL_MS, ConfigKey.LIVE_MAX_EVENT_BYTES, ConfigKey.LIVE_RETRY_MS,
            ConfigKey.CLIENT_WRITE_STALL_TIMEOUT_MS};
    private static final long WAIT_MS = 10_000;

    private LiveFixture() {
    }

    static void saveUsers() throws Exception {
        AdminOperationHelper.saveUserEntry(user(DEFINER, true, Map.of(), Map.of()));
        AdminOperationHelper
                .saveUserEntry(user(READER, false, Map.of(TestGlobals.PROJECT, PermissionLevel.READ), Map.of()));
        AdminOperationHelper.saveUserEntry(user(MANAGER, false, Map.of(TestGlobals.PROJECT, PermissionLevel.READ),
                Map.of(TestGlobals.PROJECT, ScriptPermissionLevel.MANAGE)));
    }

    private static AdminUserEntry user(String name, boolean admin, Map<String, PermissionLevel> projects,
            Map<String, ScriptPermissionLevel> scripts) {
        return new AdminUserEntry(name, "h", admin, Set.of(), new HashMap<>(projects), new HashMap<>(),
                new HashMap<>(scripts));
    }

    static void restoreConfig() {
        final var configuration = Configuration.getInstance();
        for (final var key : KEYS) {
            configuration.override(key, key.defaultValue());
        }
        IocContainer.get(LiveStreams.class).resume();
    }

    static void clearDefinitions() throws Exception {
        final var fs = IocContainer.get(FileSystem.class);
        final var cache = IocContainer.get(Cache.class);
        for (final var name : fs.metadataFiles().listEntrypointNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteEntrypoint(TestGlobals.PROJECT, name);
        }
        for (final var name : fs.metadataFiles().listMiddlewareNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteMiddleware(TestGlobals.PROJECT, name);
        }
        cache.removeEntrypointsForProject(TestGlobals.PROJECT);
        cache.removeMiddlewaresForProject(TestGlobals.PROJECT);
        IocContainer.get(EntrypointRouter.class).reload(TestGlobals.PROJECT);
        IocContainer.get(MiddlewareChains.class).reload(TestGlobals.PROJECT);
    }

    static void expose(String name, String path, String script, boolean live) throws Exception {
        final var request = new SaveEntrypointRequest(TestGlobals.PROJECT, name, "GET", path);
        request.setProcedure(new InlineProcedure(name + "Proc", script));
        request.setLive(live);
        assertInstanceOf(SaveEntrypointResponse.class, EntrypointOperationHelper.executeSave(request, DEFINER));
    }

    static void exposeLive(String name, String path, String streamCall) throws Exception {
        expose(name, path, "import args from \"args\";\nimport { stream } from \"live\";\n" + streamCall, true);
    }

    static HttpResponse get(String path, String headers) throws IOException {
        final var text = "GET " + BASE + path + " HTTP/1.1\r\n" + headers + "\r\n";
        final var head = HttpRequestHead.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.ISO_8859_1)),
                4096);
        return HttpSiteDispatcher.handle(new HttpRequest(head, "127.0.0.1", 0, () -> new byte[0]));
    }

    static Running open(String path) throws IOException {
        return open(path, "");
    }

    static Running open(String path, String headers) throws IOException {
        final var response = get(path, headers);
        assertEquals(200, response.status(), () -> new String(response.body(), StandardCharsets.UTF_8));
        return new Running(response, assertInstanceOf(LiveStream.class, response.stream()));
    }

    static void save(String id, String status) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        object.add("status", new JsonString(status));
        request.setDocument(object);
        IocContainer.get(OperationProcessor.class).processMessage(request);
    }

    static void deleteSession() {
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("session");
        IocContainer.get(OperationProcessor.class).processMessage(request);
    }

    static final class Running {
        private final HttpResponse response;
        private final LiveStream stream;
        private final Captured out = new Captured();
        private final PeerInput in = new PeerInput();
        private final Thread writer;
        private volatile Throwable failure;

        Running(HttpResponse response, LiveStream stream) {
            this.response = response;
            this.stream = stream;
            this.writer = Thread.ofVirtual().start(() -> {
                try {
                    stream.writeTo(out, in, out::close);
                } catch (IOException | RuntimeException e) {
                    failure = e;
                }
            });
        }

        HttpResponse response() {
            return response;
        }

        String text() {
            return out.text();
        }

        void awaitText(String needle) throws InterruptedException {
            out.await(needle);
        }

        int count(String needle) {
            final var text = text();
            var count = 0;
            for (var at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
                count++;
            }
            return count;
        }

        void hangUp() {
            in.hangUp();
        }

        void awaitEnd() throws InterruptedException {
            if (!writer.join(Duration.ofMillis(WAIT_MS))) {
                fail("the stream did not end; it wrote:\n" + text());
            }
            if (failure != null) {
                fail("the stream failed: " + failure + "; it wrote:\n" + text());
            }
        }

        boolean ended() {
            return !writer.isAlive();
        }

        void close() throws InterruptedException {
            in.hangUp();
            stream.close();
            writer.join(Duration.ofMillis(WAIT_MS));
        }
    }

    static final class Captured extends OutputStream {
        private final ByteArrayOutputStream written = new ByteArrayOutputStream();
        private volatile boolean closed;

        @Override
        public synchronized void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        @SuppressWarnings("NullableProblems")
        public synchronized void write(byte[] bytes, int offset, int length) throws IOException {
            if (closed) {
                throw new IOException("closed");
            }
            written.write(bytes, offset, length);
            notifyAll();
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }

        synchronized String text() {
            return written.toString(StandardCharsets.UTF_8);
        }

        synchronized void await(String needle) throws InterruptedException {
            final var deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
            while (!text().contains(needle)) {
                final var left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (left <= 0) {
                    fail("never wrote '" + needle + "'; it wrote:\n" + text());
                }
                wait(left);
            }
        }
    }

    static final class PeerInput extends InputStream {
        private final CountDownLatch hungUp = new CountDownLatch(1);

        @Override
        public int read() throws IOException {
            try {
                hungUp.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            return -1;
        }

        void hangUp() {
            hungUp.countDown();
        }
    }
}
