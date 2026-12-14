package org.ccg.mpp.unit.simplejs.internal;

import static org.ccg.mpp.unit.simplejs.internal.ServiceHarness.limits;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.ccg.mpp.simplejs.host.JdkSocketAccess;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.unit.simplejs.host.LoopbackServer;
import org.ccg.mpp.unit.simplejs.host.SocketHostBindings;
import org.junit.jupiter.api.Test;

public class ServiceSessionSocketTest {
    private static final String POOL = """
            import net from "net";
            let conn;
            export async function open(port) {
                conn = await net.connect({ host: "127.0.0.1", port });
                return true;
            }
            export async function echo(text) {
                await conn.write(text);
                const buffer = Buffer.alloc(text.length);
                let got = 0;
                while (got < text.length) {
                    got += await conn.read(buffer.subarray(got));
                }
                return buffer.toString();
            }
            export function leak() { return conn; }
            """;

    @Test
    public void test_a_socket_lives_across_calls_and_the_end_closes_it() throws Exception {
        try (var server = LoopbackServer.echo()) {
            final var harness = ServiceHarness.start(POOL, limits(10_000_000L, 5_000L, 8L << 20),
                    new JdkSocketAccess(SocketHostBindings.loopbackLimits(4, NetLimits.UNLIMITED_BYTES, 2_000)));

            assertTrue(harness.answer("open", server.port()).asJsonBoolean().getValue());
            assertEquals("first", harness.answer("echo", "first").asJsonString().getValue());
            assertEquals("second", harness.answer("echo", "second").asJsonString().getValue());
            final var leaked = harness.answer("leak").asJsonObject();
            assertEquals(Set.of("host", "port", "tls"),
                    leaked.entrySet().stream().map(Map.Entry::getKey).collect(Collectors.toSet()),
                    "a socket crosses as its plain data, never as a live socket");
            assertNull(harness.stop());

            assertTrue(server.awaitEndOfStream(ServiceHarness.WAIT_SECONDS * 1_000L),
                    "the service's socket stays open after its loop ended");
        }
    }
}
