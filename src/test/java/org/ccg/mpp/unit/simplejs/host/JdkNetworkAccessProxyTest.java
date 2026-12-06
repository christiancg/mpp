package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.config.Rule;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess.Kind;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess.NetworkException;
import org.ccg.mpp.simplejs.host.TlsSettings;
import org.ccg.mpp.utils.ProxyAddress;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class JdkNetworkAccessProxyTest {
    private static TlsFixture fixture;
    private static HttpsServer secure;

    @BeforeAll
    public static void startServer(@TempDir Path folder) throws GeneralSecurityException, IOException {
        fixture = TlsFixture.create(folder);
        secure = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        secure.setHttpsConfigurator(new HttpsConfigurator(fixture.serverContext()));
        secure.createContext("/hello", exchange -> {
            final var body = "hello over the tunnel".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        secure.start();
    }

    @AfterAll
    public static void stopServer() {
        secure.stop(0);
    }

    private static FetchRequest request(String url, boolean privateAllowed, TlsSettings tls) {
        return new FetchRequest("GET", url, Map.of(), null, 5000, -1, privateAllowed, tls);
    }

    @Test
    public void test_plain_http_goes_to_the_proxy_in_absolute_form() throws IOException {
        try (var proxy = new TinyProxy()) {
            final var network = JdkNetworkAccess.through(new ProxyAddress("127.0.0.1", proxy.port()));
            final var response = network.fetch(request("http://127.0.0.1:9/item?id=1", true, null));
            assertEquals("via proxy: GET http://127.0.0.1:9/item?id=1 HTTP/1.1", response.bodyText());
        }
    }

    @Test
    public void test_https_tunnels_through_connect_and_still_checks_the_certificate() throws IOException {
        try (var proxy = new TinyProxy()) {
            final var network = JdkNetworkAccess.through(new ProxyAddress("127.0.0.1", proxy.port()));
            final var url = "https://127.0.0.1:" + secure.getAddress().getPort() + "/hello";
            assertEquals("hello over the tunnel",
                    network.fetch(request(url, true, new TlsSettings(null, fixture.caPem(), true))).bodyText());
            assertEquals("CONNECT 127.0.0.1:" + secure.getAddress().getPort() + " HTTP/1.1",
                    proxy.requestLines().getFirst());
            assertEquals(Kind.FAILED,
                    assertThrows(NetworkException.class, () -> network.fetch(request(url, true, null))).kind());
        }
    }

    @Test
    public void test_an_unresolvable_host_reaches_the_proxy_only_when_listed_exactly() throws IOException {
        try (var proxy = new TinyProxy()) {
            final var network = JdkNetworkAccess.through(new ProxyAddress("127.0.0.1", proxy.port()));
            assertEquals("via proxy: GET http://intranet.invalid/x HTTP/1.1",
                    network.fetch(request("http://intranet.invalid/x", true, null)).bodyText());
            assertEquals(Kind.FAILED, assertThrows(NetworkException.class,
                    () -> network.fetch(request("http://intranet.invalid/x", false, null))).kind());
            assertEquals(Kind.BLOCKED, assertThrows(NetworkException.class,
                    () -> network.fetch(request("http://127.0.0.1:9/", false, null))).kind());
        }
    }

    @Test
    public void test_without_a_proxy_an_unresolvable_host_fails() {
        final var direct = JdkNetworkAccess.through(null);
        assertEquals(Kind.FAILED, assertThrows(NetworkException.class,
                () -> direct.fetch(request("http://intranet.invalid/x", true, null))).kind());
    }

    @SuppressWarnings("HttpUrlsUsage")
    @Test
    public void test_proxy_addresses_parse_and_validate() {
        assertEquals(new ProxyAddress("proxy.corp", 3128), ProxyAddress.parse("proxy.corp:3128"));
        assertEquals(new ProxyAddress("10.0.0.1", 8080), ProxyAddress.parse(" http://10.0.0.1:8080/ "));
        assertEquals(new ProxyAddress("::1", 3128), ProxyAddress.parse("[::1]:3128"));
        for (final var invalid : List.of("proxy.corp", "https://p:1", "p:0", "p:70000", ":80", "bad host:80", "p:8o")) {
            assertNull(ProxyAddress.parse(invalid), invalid);
            assertEquals("must be empty, host:port or http://host:port, but was: " + invalid,
                    Rule.proxy().check().apply(invalid));
        }
        assertNull(ProxyAddress.parse(null));
        assertNull(Rule.proxy().check().apply(""));
        assertNull(Rule.proxy().check().apply("proxy.corp:3128"));
    }
}
