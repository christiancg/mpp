package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess.Kind;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess.NetworkException;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class JdkNetworkAccessTlsTest {
    private static TlsFixture fixture;
    private static TlsFixture stranger;
    private static HttpsServer secure;
    private static HttpServer plain;
    private final JdkNetworkAccess network = new JdkNetworkAccess();

    @BeforeAll
    public static void startServers(@TempDir Path folder) throws GeneralSecurityException, IOException {
        fixture = TlsFixture.create(folder.resolve("trusted"));
        stranger = TlsFixture.create(folder.resolve("stranger"));
        secure = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        secure.setHttpsConfigurator(new HttpsConfigurator(fixture.serverContext()));
        secure.createContext("/hello", JdkNetworkAccessTlsTest::hello);
        secure.start();
        plain = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        plain.createContext("/hello", JdkNetworkAccessTlsTest::hello);
        plain.start();
    }

    @AfterAll
    public static void stopServers() {
        secure.stop(0);
        plain.stop(0);
    }

    private static void hello(HttpExchange exchange) throws IOException {
        final var body = "hello".getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static String secureUrl() {
        return "https://127.0.0.1:" + secure.getAddress().getPort() + "/hello";
    }

    private static FetchRequest request(String url, String caPem) {
        return new FetchRequest("GET", url, Map.of(), null, 5000, -1, true, caPem);
    }

    private void assertFails(String url, String caPem) {
        final var failure = assertThrows(NetworkException.class, () -> network.fetch(request(url, caPem)));
        assertEquals(Kind.FAILED, failure.kind());
    }

    @Test
    public void test_the_ca_option_trusts_a_private_ca() {
        final var response = network.fetch(request(secureUrl(), fixture.caPem()));
        assertEquals(200, response.status());
        assertEquals("hello", response.bodyText());
    }

    @Test
    public void test_without_the_ca_a_private_ca_is_refused() {
        assertFails(secureUrl(), null);
    }

    @Test
    public void test_the_ca_replaces_the_default_trust_rather_than_adding_to_it() {
        assertFails(secureUrl(), stranger.caPem());
    }

    @Test
    public void test_a_ca_with_no_certificate_fails() {
        assertFails(secureUrl(), "not a certificate");
    }

    @Test
    public void test_the_ca_is_ignored_over_plain_http() {
        final var url = "http://127.0.0.1:" + plain.getAddress().getPort() + "/hello";
        assertEquals("hello", network.fetch(request(url, fixture.caPem())).bodyText());
    }

    @Test
    public void test_a_script_reaches_a_private_ca_with_the_ca_option() {
        final var limits = new ResourceLimits(-1, 5000, -1, false, true, List.of("127.0.0.1"), -1, 5000);
        final var host = new NetworkHostBindings(new JsonObject(), null, null, limits, network);
        final var ca = fixture.caPem().replace("\n", "\\n");
        final var source = "const r = await fetch('" + secureUrl() + "', { ca: '" + ca + "' }); return await r.text();";
        assertEquals("hello", new SimpleJs().run(source, host).getValue().asJsonString().getValue());
    }
}
