package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.List;
import org.ccg.mpp.simplejs.host.JdkSocketAccess;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ScriptSocket;
import org.ccg.mpp.simplejs.host.ScriptSocketException;
import org.ccg.mpp.simplejs.host.ScriptSocketException.Kind;
import org.ccg.mpp.simplejs.host.SocketTarget;
import org.ccg.mpp.simplejs.host.TlsSettings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class JdkScriptSocketTlsTest {
    private static TlsFixture fixture;
    private final JdkSocketAccess access = new JdkSocketAccess(
            new NetLimits(true, List.of("127.0.0.1:*"), 2000, 2000, 8, 1 << 20));

    @BeforeAll
    public static void createCertificate(@TempDir Path folder) throws GeneralSecurityException {
        fixture = TlsFixture.create(folder);
    }

    private ScriptSocket connect(LoopbackServer server) {
        return access.connect(new SocketTarget("127.0.0.1", server.port(), 2000, 2000, true));
    }

    private static String echo(ScriptSocket socket, String text) {
        socket.write(text.getBytes(StandardCharsets.UTF_8));
        final var buffer = new byte[text.length()];
        final var out = new StringBuilder();
        while (out.length() < text.length()) {
            final var read = socket.read(buffer, text.length() - out.length());
            out.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    @Test
    public void test_start_tls_with_the_ca_handshakes_and_echoes() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext()); var socket = connect(server)) {
            assertFalse(socket.tls());
            socket.startTls(new TlsSettings(null, fixture.caPem(), true));
            assertTrue(socket.tls());
            assertEquals("secret", echo(socket, "secret"));
        }
    }

    @Test
    public void test_a_server_name_drives_sni_and_verification() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext()); var socket = connect(server)) {
            socket.startTls(new TlsSettings("localhost", fixture.caPem(), true));
            assertEquals("named", echo(socket, "named"));
        }
    }

    @Test
    public void test_an_untrusted_certificate_fails_and_closes() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext()); var socket = connect(server)) {
            final var failure = assertThrows(ScriptSocketException.class,
                    () -> socket.startTls(new TlsSettings(null, null, true)));
            assertEquals(Kind.TLS_FAILED, failure.kind());
            assertEquals("tls handshake failed", failure.getMessage());
            assertEquals(Kind.CLOSED,
                    assertThrows(ScriptSocketException.class, () -> socket.write(new byte[]{1})).kind());
        }
    }

    @Test
    public void test_a_host_name_mismatch_fails() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext()); var socket = connect(server)) {
            final var failure = assertThrows(ScriptSocketException.class,
                    () -> socket.startTls(new TlsSettings("other.example", fixture.caPem(), true)));
            assertEquals(Kind.TLS_FAILED, failure.kind());
        }
    }

    @Test
    public void test_reject_unauthorized_false_skips_verification() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext()); var socket = connect(server)) {
            socket.startTls(new TlsSettings("other.example", null, false));
            assertEquals("loose", echo(socket, "loose"));
        }
    }

    @Test
    public void test_a_ca_option_without_a_certificate_fails() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext()); var socket = connect(server)) {
            final var failure = assertThrows(ScriptSocketException.class,
                    () -> socket.startTls(new TlsSettings(null, "not a certificate", true)));
            assertEquals(Kind.TLS_FAILED, failure.kind());
        }
    }

    @Test
    public void test_server_name_defaults_to_the_connect_host() {
        assertEquals("db", new TlsSettings(null, null, true).serverNameOr("db"));
        assertEquals("db", new TlsSettings(" ", null, true).serverNameOr("db"));
        assertEquals("tls.example", new TlsSettings("tls.example", null, true).serverNameOr("db"));
    }
}
