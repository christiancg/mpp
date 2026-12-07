package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.FetchResponse;
import org.ccg.mpp.simplejs.host.FetchStream;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess;
import org.ccg.mpp.simplejs.host.NetworkAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.NetworkHostBindings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FetchStreamingTest {
    private static final long WAIT_SECONDS = 10;
    private final SimpleJs engine = new SimpleJs();
    private final CountDownLatch acknowledged = new CountDownLatch(1);
    private final CountDownLatch writeFailed = new CountDownLatch(1);
    private final AtomicReference<String> uploaded = new AtomicReference<>();
    private final AtomicReference<String> transferEncoding = new AtomicReference<>();
    private final AtomicBoolean stalled = new AtomicBoolean();
    private HttpServer server;
    private String base;

    @BeforeEach
    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/two-parts", this::twoParts);
        server.createContext("/ack", exchange -> {
            acknowledged.countDown();
            respond(exchange, "ok");
        });
        server.createContext("/echo", exchange -> {
            transferEncoding.set(exchange.getRequestHeaders().getFirst("transfer-encoding"));
            final var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            uploaded.set(body);
            respond(exchange, body);
        });
        server.createContext("/endless", this::endless);
        server.createContext("/stall", this::stall);
        server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    public void stop() {
        server.stop(0);
    }

    private void twoParts(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write("first".getBytes(StandardCharsets.UTF_8));
            out.flush();
            if (awaitQuietly(acknowledged)) {
                out.write("second".getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    private void endless(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        final var chunk = new byte[16 * 1024];
        try (OutputStream out = exchange.getResponseBody()) {
            for (var i = 0; i < 100_000; i++) {
                out.write(chunk);
                out.flush();
            }
        } catch (IOException closedByTheClient) {
            writeFailed.countDown();
        }
    }

    private void stall(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write("first".getBytes(StandardCharsets.UTF_8));
            out.flush();
            stalled.set(true);
            awaitQuietly(acknowledged);
        }
    }

    private static boolean awaitQuietly(CountDownLatch latch) {
        try {
            return latch.await(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        final var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private ScriptResult run(String source, long maxBytes, long timeoutMillis) {
        final var limits = new ResourceLimits(-1, 20_000, -1, false, true, List.of("127.0.0.1"), maxBytes,
                timeoutMillis);
        return engine.run("const base = '" + base + "';\n" + source,
                NetworkHostBindings.of(new JdkNetworkAccess(), limits));
    }

    private static String text(ScriptResult result) {
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    @Test
    public void test_the_first_chunk_reaches_the_script_before_the_server_has_sent_the_rest() {
        final var source = "const response = await fetch(base + '/two-parts');"
                + " const reader = response.body.getReader(); const decoder = new TextDecoder();"
                + " let text = decoder.decode((await reader.read()).value, { stream: true });"
                + " await (await fetch(base + '/ack')).text();"
                + " for (let part = await reader.read(); !part.done; part = await reader.read()) {"
                + " text += decoder.decode(part.value, { stream: true }); } return text;";
        assertEquals("firstsecond", text(run(source, -1, 5000)));
    }

    @Test
    public void test_a_readable_stream_body_is_uploaded_chunked() {
        final var source = "const parts = ['alpha-', 'beta-', 'gamma']; const encoder = new TextEncoder();"
                + " const body = new ReadableStream({ pull(controller) { const next = parts.shift();"
                + " if (next === undefined) { controller.close(); } else { controller.enqueue(encoder.encode(next)); } } });"
                + " const response = await fetch(base + '/echo', { method: 'POST', body, duplex: 'half' });"
                + " return await response.text();";
        assertEquals("alpha-beta-gamma", text(run(source, -1, 5000)));
        assertEquals("alpha-beta-gamma", uploaded.get());
        assertEquals("chunked", transferEncoding.get());
    }

    @Test
    public void test_a_stream_body_without_duplex_half_is_refused() {
        final var source = "try { await fetch(base + '/echo', { method: 'POST', body: new ReadableStream() });"
                + " return 'sent'; } catch (e) { return e.name + ': ' + e.message; }";
        assertTrue(text(run(source, -1, 5000)).startsWith("TypeError: fetch: duplex"));
    }

    @Test
    public void test_an_upload_stream_that_errors_or_yields_a_non_byte_chunk_rejects_the_fetch() {
        final var source = "const results = [];"
                + " for (const make of [(c) => c.error(new Error('broken')), (c) => { c.enqueue('text'); c.close(); }]) {"
                + " const body = new ReadableStream({ start: make });"
                + " try { await fetch(base + '/echo', { method: 'POST', body, duplex: 'half' }); results.push('sent'); }"
                + " catch (e) { results.push(e.name); } } return results.join(',');";
        assertEquals("TypeError,TypeError", text(run(source, -1, 5000)));
    }

    @Test
    public void test_cancelling_the_body_closes_the_connection() {
        final var source = "const response = await fetch(base + '/endless');"
                + " const reader = response.body.getReader(); await reader.read(); await reader.cancel();"
                + " return 'cancelled';";
        assertEquals("cancelled", text(run(source, -1, 5000)));
        assertTrue(awaitQuietly(writeFailed), "the server kept writing after the script cancelled the body");
    }

    @Test
    public void test_aborting_mid_body_errors_the_stream_with_the_abort_reason() {
        final var source = "const controller = new AbortController();"
                + " const response = await fetch(base + '/endless', { signal: controller.signal });"
                + " const reader = response.body.getReader(); await reader.read(); controller.abort();"
                + " try { while (!(await reader.read()).done) {} return 'finished'; } catch (e) { return e.name; }";
        assertEquals("AbortError", text(run(source, -1, 5000)));
    }

    @Test
    public void test_a_body_that_stalls_longer_than_the_fetch_timeout_errors() {
        final var source = "const response = await fetch(base + '/stall'); const reader = response.body.getReader();"
                + " await reader.read(); try { await reader.read(); return 'read'; } catch (e) { return e.message; }";
        final var message = text(run(source, -1, 300));
        acknowledged.countDown();
        assertTrue(stalled.get());
        assertEquals("fetch timed out while reading the body", message);
    }

    @Test
    public void test_a_full_read_past_the_cap_rejects_while_a_streamed_read_does_not() {
        final var source = "const capped = await fetch(base + '/two-parts');"
                + " let full; try { await capped.text(); full = 'read'; } catch (e) { full = e.message; }"
                + " return full;";
        acknowledged.countDown();
        assertEquals("fetch response exceeds maximum size", text(run(source, 4, 5000)));
    }

    @Test
    public void test_a_body_read_that_fails_unchecked_rejects_instead_of_ending_the_body() {
        final NetworkAccess broken = new NetworkAccess() {
            @Override
            public FetchResponse fetch(FetchRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public FetchStream open(FetchRequest request) {
                return new FetchStream(200, "OK", Map.of(), StandardCharsets.UTF_8, new InputStream() {
                    @Override
                    public int read() {
                        throw new IllegalStateException("the decoder broke");
                    }
                }, () -> {
                });
            }
        };
        final var limits = new ResourceLimits(-1, 20_000, -1, false, true, List.of("127.0.0.1"), -1, 5000);
        final var result = engine.run(
                "return await (await fetch('http://127.0.0.1/broken')).text()"
                        + ".then((text) => 'ended:' + text, (e) => e.message);",
                NetworkHostBindings.of(broken, limits));
        assertEquals("fetch: network error", text(result));
    }

    @Test
    public void test_a_body_the_script_never_reads_is_closed_when_the_run_ends() {
        assertEquals("200", text(run("return String((await fetch(base + '/endless')).status);", -1, -1)));
        assertTrue(awaitQuietly(writeFailed), "the server kept writing after the run ended");
    }
}
