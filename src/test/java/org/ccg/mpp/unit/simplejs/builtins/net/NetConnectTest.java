package org.ccg.mpp.unit.simplejs.builtins.net;

import static org.ccg.mpp.unit.simplejs.builtins.net.NetModuleTest.portArgs;
import static org.ccg.mpp.unit.simplejs.builtins.net.NetModuleTest.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.LoopbackServer;
import org.ccg.mpp.unit.simplejs.host.SocketHostBindings;
import org.junit.jupiter.api.Test;

public class NetConnectTest {
    private static final String NET = "import net from \"net\";\nimport args from \"args\";\n";
    private static final String TARGET = "{ host: \"127.0.0.1\", port: Number(args.port) }";
    private final SimpleJs engine = new SimpleJs();

    private ScriptResult run(JsonObject args, NetLimits limits, String body) {
        return engine.run(NET + body, SocketHostBindings.of(args, limits));
    }

    private static NetLimits limits(int maxSockets, long maxBytes) {
        return SocketHostBindings.loopbackLimits(maxSockets, maxBytes, 2000);
    }

    @Test
    public void test_invalid_options_are_type_errors() {
        final var result = run(new JsonObject(), limits(8, 1024), """
                const attempts = [undefined, "127.0.0.1", {}, { host: "" }, { host: 5, port: 1 },
                    { host: "127.0.0.1" }, { host: "127.0.0.1", port: 0 }, { host: "127.0.0.1", port: 70000 },
                    { host: "127.0.0.1", port: 1.5 }, { host: "127.0.0.1", port: "80" },
                    { host: "127.0.0.1", port: 80, ca: 7 }, { host: "127.0.0.1", port: 80, serverName: {} }];
                const messages = [];
                for (const options of attempts) {
                    messages.push(await net.connect(options).catch(e => e.constructor.name + ": " + e.message));
                }
                return messages.join("\\n");
                """);
        final var lines = text(result).split("\n");
        assertEquals(12, lines.length);
        for (final var line : lines) {
            assertTrue(line.startsWith("TypeError: net"), line);
        }
        assertEquals("TypeError: net.connect: port must be an integer from 1 to 65535", lines[6]);
        assertEquals("TypeError: net: ca must be a string", lines[10]);
    }

    @Test
    public void test_without_socket_access_the_import_works_but_connect_is_refused() {
        final var result = engine.run(NET + "return await net.connect(" + TARGET + ").catch(e => e.message);",
                SocketHostBindings.of(new JsonObject(), null));
        assertEquals("net is not available here", text(result));
    }

    @Test
    public void test_disabled_limits_refuse_connect() {
        final var disabled = new NetLimits(false, List.of("*"), 2000, 2000, 8, 1024);
        final var result = run(new JsonObject(), disabled,
                "return await net.connect(" + TARGET + ").catch(e => e.message);");
        assertEquals("net is not available here", text(result));
    }

    @Test
    public void test_a_wildcard_allowlist_refuses_loopback_like_any_private_address() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var wildcard = new NetLimits(true, List.of("*"), 2000, 2000, 8, 1024);
            final var result = run(portArgs(server), wildcard,
                    "return await net.connect(" + TARGET + ").catch(e => e.message);");
            assertEquals("net: host not allowed", text(result));
        }
    }

    @Test
    public void test_a_refused_port_is_an_opaque_connect_failure() throws IOException {
        final int closedPort;
        try (var probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        final var args = new JsonObject();
        args.add("port", Integer.toString(closedPort));
        final var result = run(args, limits(8, 1024),
                "return await net.connect(" + TARGET + ").catch(e => e.message);");
        assertEquals("net: connect failed", text(result));
    }

    @Test
    public void test_the_socket_cap_counts_open_sockets_only() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(portArgs(server), limits(1, 1024), """
                    const first = await net.connect(%1$s);
                    const refused = await net.connect(%1$s).catch(e => e.message);
                    first.close();
                    const again = await net.connect(%1$s);
                    again.close();
                    return refused + "|" + again.port;
                    """.formatted(TARGET));
            assertEquals("net: too many sockets|" + server.port(), text(result));
        }
    }

    @Test
    public void test_a_failed_connect_gives_its_socket_slot_back() {
        final var args = new JsonObject();
        args.add("port", "1");
        final var result = run(args, limits(1, 1024), """
                await net.connect(%1$s).catch(() => null);
                return await net.connect(%1$s).catch(e => e.message);
                """.formatted(TARGET));
        assertEquals("net: connect failed", text(result));
    }

    @Test
    public void test_the_byte_budget_covers_reads_and_writes() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(portArgs(server), limits(8, 6), """
                    const conn = await net.connect(%s);
                    const tooBig = await conn.write("1234567").catch(e => e.message);
                    await conn.write("1234");
                    const buf = Buffer.alloc(8);
                    let got = 0;
                    while (got < 2) {
                        got += await conn.read(buf.subarray(got, 2));
                    }
                    const spent = await conn.read(buf).catch(e => e.message);
                    conn.close();
                    return [tooBig, got, spent].join("|");
                    """.formatted(TARGET));
            assertEquals("net: byte budget exceeded|2|net: byte budget exceeded", text(result));
        }
    }

    @Test
    public void test_a_using_declaration_closes_the_socket() throws IOException, InterruptedException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(portArgs(server), limits(8, 1024), """
                    {
                        using conn = await net.connect(%s);
                        await conn.write("x");
                    }
                    return "done";
                    """.formatted(TARGET));
            assertEquals("done", text(result));
            assertTrue(server.awaitEndOfStream(2000));
        }
    }

    @Test
    public void test_the_end_of_a_run_closes_its_open_sockets() throws IOException, InterruptedException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(portArgs(server), limits(8, 1024),
                    "const conn = await net.connect(" + TARGET + "); await conn.write('x'); return 'left open';");
            assertEquals("left open", text(result));
            assertTrue(server.awaitEndOfStream(2000));
        }
    }

    @Test
    public void test_a_deadline_with_a_parked_read_still_closes_the_socket() throws IOException, InterruptedException {
        try (var server = LoopbackServer.silent()) {
            final var result = engine.run(
                    NET + "const conn = await net.connect(" + TARGET + ");"
                            + " await conn.read(Buffer.alloc(1)); return 'unreachable';",
                    SocketHostBindings.of(portArgs(server), SocketHostBindings.loopbackLimits(8, 1024, 10_000), 300));
            assertTrue(result.isError());
            assertTrue(server.awaitEndOfStream(2000));
        }
    }
}
