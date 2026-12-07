package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.simplejs.host.JdkSocketAccess;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ScriptSocketException;
import org.ccg.mpp.simplejs.host.ScriptSocketException.Kind;
import org.ccg.mpp.simplejs.host.SocketTarget;
import org.junit.jupiter.api.Test;

public class JdkSocketAccessTest {
    private static final NetLimits LIMITS = new NetLimits(true, List.of("*"), 2000, 2000, 8, 1 << 20);
    private final JdkSocketAccess access = new JdkSocketAccess(LIMITS);

    private static SocketTarget loopback(int port, boolean privateAllowed, long readTimeoutMillis) {
        return new SocketTarget("127.0.0.1", port, 2000, readTimeoutMillis, privateAllowed);
    }

    private static ScriptSocketException failure(Runnable action) {
        return assertThrows(ScriptSocketException.class, action::run);
    }

    private ScriptSocketException connectFailure(SocketTarget target) {
        try (var unexpected = access.connect(target)) {
            return fail("connected to " + target + " as " + unexpected);
        } catch (ScriptSocketException refused) {
            return refused;
        }
    }

    @Test
    public void test_limits_are_the_ones_it_was_built_with() {
        assertSame(LIMITS, access.limits());
    }

    @Test
    public void test_a_wildcard_entry_refuses_loopback() throws IOException {
        try (var server = LoopbackServer.echo()) {
            final var refused = connectFailure(loopback(server.port(), false, 2000));
            assertEquals(Kind.BLOCKED, refused.kind());
            assertEquals("host not allowed", refused.getMessage());
        }
    }

    @Test
    public void test_an_exact_entry_opens_loopback() throws IOException {
        try (var server = LoopbackServer.echo(); var socket = access.connect(loopback(server.port(), true, 2000))) {
            socket.write("ping".getBytes(StandardCharsets.UTF_8));
            final var buffer = new byte[4];
            var got = 0;
            while (got < 4) {
                final var chunk = new byte[4 - got];
                final var read = socket.read(chunk, chunk.length);
                System.arraycopy(chunk, 0, buffer, got, read);
                got += read;
            }
            assertArrayEquals("ping".getBytes(StandardCharsets.UTF_8), buffer);
            assertFalse(socket.tls());
        }
    }

    @Test
    public void test_a_refused_port_and_an_unknown_host_fail_alike() throws IOException {
        final int closedPort;
        try (var probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        final var refused = connectFailure(loopback(closedPort, true, 2000));
        final var unknown = connectFailure(new SocketTarget("no-such-host.invalid", 5432, 2000, 2000, true));
        assertEquals(Kind.FAILED, refused.kind());
        assertEquals("connect failed", refused.getMessage());
        assertEquals(Kind.FAILED, unknown.kind());
        assertEquals("connect failed", unknown.getMessage());
    }

    @Test
    public void test_an_unreachable_address_answers_without_connect_detail() {
        final var failure = connectFailure(new SocketTarget("192.0.2.1", 9, 200, 200, true));
        assertTrue(Set.of("connect timed out", "connect failed").contains(failure.getMessage()), failure.getMessage());
    }

    @Test
    public void test_a_read_timeout_closes_the_socket() throws IOException {
        try (var server = LoopbackServer.silent(); var socket = access.connect(loopback(server.port(), true, 100))) {
            final var timedOut = failure(() -> socket.read(new byte[4], 4));
            assertEquals(Kind.TIMED_OUT, timedOut.kind());
            assertEquals("read timed out", timedOut.getMessage());
            assertEquals(Kind.CLOSED, failure(() -> socket.read(new byte[4], 4)).kind());
            assertEquals(Kind.CLOSED, failure(() -> socket.write(new byte[]{1})).kind());
        }
    }

    @Test
    public void test_end_of_stream_reads_minus_one() throws IOException {
        final var greeting = "hello".getBytes(StandardCharsets.UTF_8);
        try (var server = LoopbackServer.greetAndClose(greeting);
                var socket = access.connect(loopback(server.port(), true, 2000))) {
            final var buffer = new byte[16];
            final var read = socket.read(buffer, buffer.length);
            assertArrayEquals(greeting, Arrays.copyOf(buffer, read));
            assertEquals(-1, socket.read(buffer, buffer.length));
        }
    }
}
