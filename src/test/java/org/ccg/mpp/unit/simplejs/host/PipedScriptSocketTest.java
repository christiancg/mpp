package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import org.ccg.mpp.simplejs.host.PipedScriptSocket;
import org.ccg.mpp.simplejs.host.ScriptSocketException;
import org.junit.jupiter.api.Test;

public class PipedScriptSocketTest {
    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void test_bytes_arrive_in_order_with_partial_reads() {
        try (var pair = PipedScriptSocket.open(1000)) {
            pair.client().write(bytes("hello"));
            pair.client().write(bytes(" world"));
            final var into = new byte[4];
            assertEquals(4, pair.peer().read(into, 4));
            assertArrayEquals(bytes("hell"), into);
            final var rest = new byte[32];
            final var count = pair.peer().read(rest, 32);
            assertEquals("o world", new String(rest, 0, count, StandardCharsets.UTF_8));
            pair.peer().write(bytes("back"));
            assertEquals(4, pair.client().read(rest, 32));
        }
    }

    @Test
    public void test_close_ends_the_peer_stream() {
        try (var pair = PipedScriptSocket.open(1000)) {
            pair.client().write(bytes("last"));
            pair.client().close();
            final var into = new byte[16];
            assertEquals(4, pair.peer().read(into, 16));
            assertEquals(-1, pair.peer().read(into, 16));
            final var closed = assertThrows(ScriptSocketException.class, () -> pair.client().read(into, 16));
            assertEquals(ScriptSocketException.Kind.CLOSED, closed.kind());
            assertThrows(ScriptSocketException.class, () -> pair.peer().write(bytes("x")));
            assertThrows(ScriptSocketException.class, () -> pair.client().write(bytes("x")));
        }
    }

    @Test
    public void test_read_times_out() {
        try (var pair = PipedScriptSocket.open(20)) {
            final var timeout = assertThrows(ScriptSocketException.class, () -> pair.client().read(new byte[1], 1));
            assertEquals(ScriptSocketException.Kind.TIMED_OUT, timeout.kind());
        }
    }

    @Test
    public void test_tls_is_marked_without_a_handshake() {
        try (var pair = PipedScriptSocket.open(0)) {
            assertFalse(pair.client().tls());
            pair.client().startTls(null);
            assertTrue(pair.client().tls());
            assertFalse(pair.peer().tls());
        }
    }

    @Test
    public void test_concurrent_writer_and_reader_move_more_than_the_buffer() throws Exception {
        try (var pair = PipedScriptSocket.open(5000)) {
            final var payload = new byte[300_000];
            Arrays.fill(payload, (byte) 7);
            payload[payload.length - 1] = 9;
            final var writer = Thread.ofVirtual().start(() -> {
                pair.client().write(payload);
                pair.client().close();
            });
            final var received = new ByteArrayOutputStream();
            final var chunk = new byte[10_000];
            for (var count = pair.peer().read(chunk, chunk.length); count >= 0; count = pair.peer().read(chunk,
                    chunk.length)) {
                received.write(chunk, 0, count);
            }
            assertTrue(writer.join(Duration.ofSeconds(5)));
            assertArrayEquals(payload, received.toByteArray());
        }
    }

    @Test
    public void test_a_blocked_writer_is_released_when_the_reader_closes() throws Exception {
        try (var pair = PipedScriptSocket.open(0)) {
            final var failure = new ScriptSocketException[1];
            final var writer = Thread.ofVirtual().start(() -> {
                try {
                    pair.client().write(new byte[200_000]);
                } catch (ScriptSocketException closed) {
                    failure[0] = closed;
                }
            });
            pair.peer().close();
            assertTrue(writer.join(Duration.ofSeconds(5)));
            assertEquals(ScriptSocketException.Kind.CLOSED, failure[0].kind());
        }
    }
}
