package org.ccg.mpp.unit.simplejs.builtins.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.LoopbackServer;
import org.ccg.mpp.unit.simplejs.host.SocketHostBindings;
import org.junit.jupiter.api.Test;

public class NetRunTest {
    private static final String TRANSFER = """
            import net from "net";
            import args from "args";
            const port = Number(args.port);
            const conn = await net.connect({ host: "127.0.0.1", port });
            const chunk = "x".repeat(100000);
            const buffer = Buffer.alloc(chunk.length);
            for (let round = 0; round < 6; round++) {
                await conn.write(chunk);
                let got = 0;
                while (got < chunk.length) {
                    got += await conn.read(buffer.subarray(got));
                }
            }
            const second = await net.connect({ host: "127.0.0.1", port });
            let third = "none";
            try { await net.connect({ host: "127.0.0.1", port }); } catch (e) { third = e.message; }
            second.close();
            return third;
            """;

    private static ScriptResult transfer(LoopbackServer server, long maxBytes) {
        return new SimpleJs().run(TRANSFER, SocketHostBindings.of(NetModuleTest.portArgs(server),
                SocketHostBindings.loopbackLimits(2, maxBytes, 2_000)));
    }

    @Test
    public void test_the_service_variant_has_no_byte_budget_but_keeps_its_socket_cap() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = transfer(server, NetLimits.UNLIMITED_BYTES);

            assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
            assertEquals("net: too many sockets", result.getValue().asJsonString().getValue());
        }
    }

    @Test
    public void test_an_ordinary_run_still_stops_at_its_byte_budget() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var result = transfer(server, 1L << 20);

            assertEquals("net: byte budget exceeded", result.getErrorMessage());
        }
    }

    @Test
    public void test_service_limits_take_the_service_socket_cap() {
        final var configuration = Configuration.getInstance();
        configuration.override(ConfigKey.SERVICE_NET_MAX_SOCKETS, "3");
        try {
            final var limits = NetLimits.forService(configuration);

            assertEquals(3, limits.maxSockets());
            assertEquals(NetLimits.UNLIMITED_BYTES, limits.maxBytes());
            assertEquals(NetLimits.fromConfiguration(configuration).allowlist(), limits.allowlist());
        } finally {
            configuration.override(ConfigKey.SERVICE_NET_MAX_SOCKETS, ConfigKey.SERVICE_NET_MAX_SOCKETS.defaultValue());
        }
    }
}
