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

public class JdkScriptSocketClientCertTest {
    private static TlsFixture fixture;
    private static TlsFixture stranger;
    private final JdkSocketAccess access = new JdkSocketAccess(
            new NetLimits(true, List.of("127.0.0.1:*"), 2000, 2000, 8, 1 << 20));

    @BeforeAll
    public static void createCertificates(@TempDir Path folder) throws GeneralSecurityException {
        fixture = TlsFixture.create(folder.resolve("trusted"));
        stranger = TlsFixture.create(folder.resolve("stranger"));
    }

    private ScriptSocket connect(LoopbackServer server) {
        return access.connect(new SocketTarget("127.0.0.1", server.port(), 2000, 2000, true));
    }

    private static TlsSettings presenting(TlsFixture identity, String caPem, boolean rejectUnauthorized) {
        return new TlsSettings(null, caPem, rejectUnauthorized, identity.clientCertPem(), identity.clientKeyPem());
    }

    private static String echo(ScriptSocket socket, String text) {
        socket.write(text.getBytes(StandardCharsets.UTF_8));
        final var buffer = new byte[text.length()];
        final var out = new StringBuilder();
        while (out.length() < text.length()) {
            final var read = socket.read(buffer, text.length() - out.length());
            if (read < 0) {
                throw new ScriptSocketException(Kind.CLOSED, "connection closed");
            }
            out.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    private static void assertRefused(ScriptSocket socket, TlsSettings settings) {
        final var failure = assertThrows(ScriptSocketException.class, () -> {
            socket.startTls(settings);
            echo(socket, "nope");
        });
        assertTrue(failure.kind() == Kind.TLS_FAILED || failure.kind() == Kind.FAILED || failure.kind() == Kind.CLOSED,
                failure.kind().name());
    }

    @Test
    public void test_a_server_that_requires_a_client_certificate_accepts_the_trusted_one() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            socket.startTls(presenting(fixture, fixture.caPem(), true));
            assertEquals("mutual", echo(socket, "mutual"));
        }
    }

    @Test
    public void test_the_client_certificate_works_with_reject_unauthorized_false() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            socket.startTls(presenting(fixture, null, false));
            assertEquals("loose", echo(socket, "loose"));
        }
    }

    @Test
    public void test_without_a_client_certificate_the_server_refuses() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            assertRefused(socket, new TlsSettings(null, fixture.caPem(), true));
        }
    }

    @Test
    public void test_an_untrusted_client_certificate_is_refused() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            assertRefused(socket, presenting(stranger, fixture.caPem(), true));
        }
    }

    @Test
    public void test_a_client_certificate_does_not_replace_server_verification() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            final var failure = assertThrows(ScriptSocketException.class,
                    () -> socket.startTls(presenting(fixture, null, true)));
            assertEquals(Kind.TLS_FAILED, failure.kind());
        }
    }

    @Test
    public void test_a_key_that_does_not_belong_to_the_certificate_fails_before_the_handshake() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            final var failure = assertThrows(ScriptSocketException.class, () -> socket.startTls(
                    new TlsSettings(null, fixture.caPem(), true, fixture.clientCertPem(), stranger.clientKeyPem())));
            assertEquals(Kind.TLS_FAILED, failure.kind());
        }
    }

    @Test
    public void test_an_unreadable_key_fails_the_handshake() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            final var failure = assertThrows(ScriptSocketException.class, () -> socket
                    .startTls(new TlsSettings(null, fixture.caPem(), true, fixture.clientCertPem(), "not a key")));
            assertEquals(Kind.TLS_FAILED, failure.kind());
        }
    }

    @Test
    public void test_a_cert_option_without_a_certificate_fails_the_handshake() throws IOException {
        try (var server = LoopbackServer.mutualTlsEcho(fixture.mutualServerContext()); var socket = connect(server)) {
            final var failure = assertThrows(ScriptSocketException.class, () -> socket
                    .startTls(new TlsSettings(null, fixture.caPem(), true, "no certificate", fixture.clientKeyPem())));
            assertEquals(Kind.TLS_FAILED, failure.kind());
        }
    }

    @Test
    public void test_presents_a_certificate_only_with_both_halves() {
        assertTrue(presenting(fixture, null, true).presentsCertificate());
        assertFalse(new TlsSettings(null, null, true, "cert", null).presentsCertificate());
        assertFalse(new TlsSettings(null, null, true, null, "key").presentsCertificate());
    }
}
