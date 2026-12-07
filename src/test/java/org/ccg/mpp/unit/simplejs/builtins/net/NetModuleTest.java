package org.ccg.mpp.unit.simplejs.builtins.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.LoopbackServer;
import org.ccg.mpp.unit.simplejs.host.SocketHostBindings;
import org.junit.jupiter.api.Test;

public class NetModuleTest {
    private static final String CONNECT = """
            import net from "net";
            import args from "args";
            const conn = await net.connect({ host: "127.0.0.1", port: Number(args.port) });
            """;
    private static final String READ_ALL = """
            async function readAll(conn, size) {
                const buf = Buffer.alloc(size);
                let got = 0;
                while (got < size) {
                    const n = await conn.read(buf.subarray(got));
                    if (n === null) {
                        break;
                    }
                    got += n;
                }
                return buf.subarray(0, got).toString();
            }
            """;
    private final SimpleJs engine = new SimpleJs();

    static JsonObject portArgs(LoopbackServer server) {
        final var args = new JsonObject();
        args.add("port", Integer.toString(server.port()));
        return args;
    }

    private ScriptResult run(LoopbackServer server, NetLimits limits, String body) {
        return engine.run(READ_ALL + CONNECT + body, SocketHostBindings.of(portArgs(server), limits));
    }

    private ScriptResult run(LoopbackServer server, String body) {
        return run(server, SocketHostBindings.loopbackLimits(8, 1 << 20, 2000), body);
    }

    static String text(ScriptResult result) {
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    @Test
    public void test_an_echo_round_trip_takes_strings_buffers_and_typed_arrays() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(server, """
                    await conn.write("hi ");
                    await conn.write(Buffer.from("there "));
                    await conn.write(new Uint8Array([0x6f, 0x6b]));
                    const echoed = await readAll(conn, 11);
                    const described = [conn.host, conn.port === Number(args.port), conn.tls].join(",");
                    conn.close();
                    return echoed + "|" + described;
                    """);
            assertEquals("hi there ok|127.0.0.1,true,false", text(result));
        }
    }

    @Test
    public void test_write_resolves_the_byte_count() throws IOException {
        try (var server = LoopbackServer.echo()) {
            assertEquals("5", text(run(server,
                    "const n = await conn.write('héllo'.slice(0, 4)); conn.close();" + " return String(n);")));
        }
    }

    @Test
    public void test_read_returns_null_at_end_of_stream() throws IOException {
        try (var server = LoopbackServer.greetAndClose("bye".getBytes(StandardCharsets.UTF_8))) {
            final var result = run(server, """
                    const greeting = await readAll(conn, 3);
                    const next = await conn.read(Buffer.alloc(4));
                    return greeting + ":" + next;
                    """);
            assertEquals("bye:null", text(result));
        }
    }

    @Test
    public void test_a_zero_length_read_resolves_zero() throws IOException {
        try (var server = LoopbackServer.silent()) {
            assertEquals("0", text(
                    run(server, "const n = await conn.read(new Uint8Array(0)); conn.close();" + " return String(n);")));
        }
    }

    @Test
    public void test_one_read_and_one_write_may_be_pending_at_once() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(server, """
                    const first = conn.read(Buffer.alloc(4));
                    const second = await conn.read(Buffer.alloc(4)).catch(e => e.message);
                    const tls = await conn.startTls().catch(e => e.message);
                    await conn.write("full");
                    const n = await first;
                    conn.close();
                    return [second, tls, n].join("|");
                    """);
            assertEquals("net: a read is already pending|net: startTls needs an idle plaintext socket|4", text(result));
        }
    }

    @Test
    public void test_a_second_pending_write_is_refused() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(server, """
                    const first = conn.write("a");
                    const second = await conn.write("b").catch(e => e.message);
                    await first;
                    conn.close();
                    return second;
                    """);
            assertEquals("net: a write is already pending", text(result));
        }
    }

    @Test
    public void test_a_closed_socket_refuses_everything_and_close_is_idempotent() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(server, """
                    conn.close();
                    conn.close();
                    const read = await conn.read(Buffer.alloc(1)).catch(e => e.message);
                    const write = await conn.write("x").catch(e => e.message);
                    const tls = await conn.startTls().catch(e => e.message);
                    return [read, write, tls].join("|");
                    """);
            assertEquals("net: connection closed|net: connection closed|net: connection closed", text(result));
        }
    }

    @Test
    public void test_close_during_a_pending_read_rejects_it_as_closed() throws IOException {
        try (var server = LoopbackServer.silent()) {
            final var result = run(server, """
                    const pending = conn.read(Buffer.alloc(4)).catch(e => e.constructor.name + ": " + e.message);
                    conn.close();
                    return await pending;
                    """);
            assertEquals("Error: net: connection closed", text(result));
        }
    }

    @Test
    public void test_bad_arguments_are_type_errors() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(server, """
                    const read = await conn.read("nope").catch(e => e.constructor.name + ": " + e.message);
                    const write = await conn.write(42).catch(e => e.constructor.name + ": " + e.message);
                    const tls = await conn.startTls(5).catch(e => e.constructor.name + ": " + e.message);
                    conn.close();
                    return [read, write, tls].join("|");
                    """);
            assertEquals("TypeError: net: read expects a Buffer or Uint8Array"
                    + "|TypeError: net: write expects a Buffer, Uint8Array or string"
                    + "|TypeError: net: TLS options must be an object", text(result));
        }
    }

    @Test
    public void test_a_read_timeout_rejects_and_closes() throws IOException {
        try (var server = LoopbackServer.silent()) {
            final var result = run(server, SocketHostBindings.loopbackLimits(8, 1 << 20, 100), """
                    const timedOut = await conn.read(Buffer.alloc(1)).catch(e => e.message);
                    const after = await conn.write("x").catch(e => e.message);
                    return timedOut + "|" + after;
                    """);
            assertEquals("net: read timed out|net: connection closed", text(result));
        }
    }

    @Test
    public void test_the_read_buffer_is_rechecked_when_the_read_lands() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = run(server, """
                    const shrinking = new ArrayBuffer(8, { maxByteLength: 8 });
                    const view = new Uint8Array(shrinking);
                    const shrunk = conn.read(view);
                    shrinking.resize(2);
                    await conn.write("abcdefgh");
                    const n = await shrunk;
                    const detaching = new ArrayBuffer(8);
                    const detached = conn.read(new Uint8Array(detaching));
                    detaching.transfer();
                    await conn.write("x");
                    const message = await detached.catch(e => e.message);
                    conn.close();
                    return n + ":" + String.fromCharCode(...view) + "|" + message;
                    """);
            assertTrue(text(result).matches("[12]:a.*\\|net: the read buffer was detached"), text(result));
        }
    }

    @Test
    public void test_net_errors_are_error_instances() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var limits = new NetLimits(true, List.of("127.0.0.1:" + server.port()), 2000, 2000, 8, 1 << 20);
            final var result = run(server, limits, """
                    conn.close();
                    const other = await net.connect({ host: "127.0.0.1", port: Number(args.port) + 1 })
                            .catch(e => (e instanceof Error) + ":" + e.message);
                    return other;
                    """);
            assertEquals("true:net: host not allowed", text(result));
        }
    }
}
