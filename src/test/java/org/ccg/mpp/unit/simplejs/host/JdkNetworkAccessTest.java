package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class JdkNetworkAccessTest {
    private HttpServer server;
    private String baseUrl;
    private final String[] lastMethod = new String[1];
    private final String[] lastBody = new String[1];

    @BeforeEach
    public void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            lastMethod[0] = exchange.getRequestMethod();
            lastBody[0] = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            final var body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("X-Test", "yes");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/missing", exchange -> {
            final var body = "nope".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/bytes", exchange -> {
            final var body = exchange.getRequestBody().readAllBytes();
            final var answer = body.length > 0 ? body : allByteValues();
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.createContext("/latin1", exchange -> {
            final var body = "café".getBytes(StandardCharsets.ISO_8859_1);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=ISO-8859-1");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    public void tearDown() {
        server.stop(0);
    }

    private static FetchRequest loopback(String method, String url, Map<String, String> headers, String body) {
        return new FetchRequest(method, url, headers, body == null ? null : body.getBytes(StandardCharsets.UTF_8), 2000,
                -1, true, null);
    }

    private static byte[] allByteValues() {
        final var bytes = new byte[256];
        for (var i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        return bytes;
    }

    @Test
    public void test_a_binary_response_keeps_every_byte() {
        final var response = new JdkNetworkAccess().fetch(loopback("GET", baseUrl + "/bytes", Map.of(), null));
        assertArrayEquals(allByteValues(), response.body());
    }

    @Test
    public void test_a_binary_request_body_is_sent_as_is() {
        final var sent = new byte[]{(byte) 255, 0, (byte) 128, 1};
        final var request = new FetchRequest("POST", baseUrl + "/bytes", Map.of(), sent, 2000, -1, true, null);
        assertArrayEquals(sent, new JdkNetworkAccess().fetch(request).body());
    }

    @Test
    public void test_the_response_charset_decodes_the_text() {
        final var response = new JdkNetworkAccess().fetch(loopback("GET", baseUrl + "/latin1", Map.of(), null));
        assertEquals(StandardCharsets.ISO_8859_1, response.charset());
        assertEquals("café", response.bodyText());
    }

    @Test
    public void test_get_round_trip() {
        final var network = new JdkNetworkAccess();
        final var response = network.fetch(loopback("GET", baseUrl + "/echo", Map.of(), null));
        assertEquals(200, response.status());
        final var testHeader = response.headers().entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase("X-Test")).map(Map.Entry::getValue).findFirst();
        assertEquals("yes", testHeader.orElse(null));
        assertTrue(response.bodyText().contains("\"ok\":true"));
    }

    @Test
    public void test_post_forwards_body() {
        final var network = new JdkNetworkAccess();
        network.fetch(loopback("POST", baseUrl + "/echo", Map.of("X-A", "1"), "payload"));
        assertEquals("POST", lastMethod[0]);
        assertEquals("payload", lastBody[0]);
    }

    @Test
    public void test_not_found_status() {
        final var network = new JdkNetworkAccess();
        final var response = network.fetch(loopback("GET", baseUrl + "/missing", Map.of(), null));
        assertEquals(404, response.status());
        assertEquals("Not Found", response.statusText());
    }

    @Test
    public void test_connection_failure_throws() {
        final var network = new JdkNetworkAccess();
        assertThrows(JdkNetworkAccess.NetworkException.class, () -> network
                .fetch(new FetchRequest("GET", "http://127.0.0.1:1/x", Map.of(), null, 500, -1, true, null)));
    }

    @Test
    public void test_end_to_end_script() {
        final var engine = new SimpleJs();
        final var limits = new ResourceLimits(-1, 5000, -1, false, true, List.of("127.0.0.1"), -1, 2000);
        final var host = NetworkHostBindings.of(new JdkNetworkAccess(), limits);
        final var source = "const r = await fetch('" + baseUrl + "/echo'); const j = await r.json(); return j.ok;";
        final var result = engine.run(source, host);
        assertTrue(result.getValue().asJsonBoolean().getValue());
    }
}
