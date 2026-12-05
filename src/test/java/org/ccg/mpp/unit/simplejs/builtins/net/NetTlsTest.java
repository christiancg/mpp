package org.ccg.mpp.unit.simplejs.builtins.net;

import static org.ccg.mpp.unit.simplejs.builtins.net.NetModuleTest.portArgs;
import static org.ccg.mpp.unit.simplejs.builtins.net.NetModuleTest.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.LoopbackServer;
import org.ccg.mpp.unit.simplejs.host.SocketHostBindings;
import org.ccg.mpp.unit.simplejs.host.TlsFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class NetTlsTest {
    private static final String NET = "import net from \"net\";\nimport args from \"args\";\n";
    private static TlsFixture fixture;
    private final SimpleJs engine = new SimpleJs();

    @BeforeAll
    public static void createCertificate(@TempDir Path folder) throws GeneralSecurityException {
        fixture = TlsFixture.create(folder);
    }

    private ScriptResult run(LoopbackServer server, String body) {
        final var args = portArgs(server);
        args.add("ca", fixture.caPem());
        return engine.run(NET + body, SocketHostBindings.of(args, SocketHostBindings.loopbackLimits(8, 1 << 20, 2000)));
    }

    private static String echoOnce(String connect) {
        return connect + """
                await conn.write("secure");
                const buf = Buffer.alloc(6);
                let got = 0;
                while (got < 6) {
                    got += await conn.read(buf.subarray(got));
                }
                const answer = buf.toString() + ":" + conn.tls;
                conn.close();
                return answer;
                """;
    }

    @Test
    public void test_tls_on_connect_handshakes_right_away() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext())) {
            final var result = run(server, echoOnce("const conn = await net.connect({ host: \"127.0.0.1\","
                    + " port: Number(args.port), tls: true, ca: args.ca });\n"));
            assertEquals("secure:true", text(result));
        }
    }

    @Test
    public void test_start_tls_upgrades_a_plain_connection() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext())) {
            final var result = run(server, echoOnce("""
                    const conn = await net.connect({ host: "127.0.0.1", port: Number(args.port) });
                    const before = conn.tls;
                    await conn.startTls({ serverName: "localhost", ca: args.ca });
                    if (before) {
                        throw new Error("was already tls");
                    }
                    """));
            assertEquals("secure:true", text(result));
        }
    }

    @Test
    public void test_an_untrusted_certificate_fails_the_handshake_and_closes() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext())) {
            final var result = run(server, """
                    const conn = await net.connect({ host: "127.0.0.1", port: Number(args.port) });
                    const failed = await conn.startTls().catch(e => e.message);
                    const after = await conn.write("x").catch(e => e.message);
                    return failed + "|" + after;
                    """);
            assertEquals("net: tls handshake failed|net: connection closed", text(result));
        }
    }

    @Test
    public void test_a_failed_tls_connect_rejects_and_frees_the_slot() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext())) {
            final var result = run(server, """
                    const failed = await net.connect({ host: "127.0.0.1", port: Number(args.port), tls: true })
                            .catch(e => e.message);
                    const conn = await net.connect({ host: "127.0.0.1", port: Number(args.port), tls: true,
                            rejectUnauthorized: false });
                    const tls = conn.tls;
                    conn.close();
                    return failed + "|" + tls;
                    """);
            assertEquals("net: tls handshake failed|true", text(result));
        }
    }

    @Test
    public void test_start_tls_twice_is_refused() throws IOException {
        try (var server = LoopbackServer.tlsEcho(fixture.serverContext())) {
            final var result = run(server, """
                    const conn = await net.connect({ host: "127.0.0.1", port: Number(args.port) });
                    await conn.startTls({ ca: args.ca });
                    const again = await conn.startTls({ ca: args.ca }).catch(e => e.message);
                    conn.close();
                    return again;
                    """);
            assertEquals("net: startTls needs an idle plaintext socket", text(result));
        }
    }
}
