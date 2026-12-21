package org.ccg.mpp.unit.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.http.HttpBody;
import org.ccg.mpp.http.HttpLimits;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.http.HttpResponseWriter;
import org.ccg.mpp.http.HttpServer;
import org.ccg.mpp.http.OpenEndedBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

public class OpenEndedResponseTest {
    private static final long READ_TIMEOUT_MS = 200;
    private static final String GREETING = "hello\n";
    private final HttpServer server = new HttpServer();
    private final CountDownLatch peerGone = new CountDownLatch(1);

    @AfterEach
    void stop() {
        server.stopAccepting();
    }

    private final OpenEndedBody body = (out, in, _) -> {
        out.write(GREETING.getBytes(StandardCharsets.UTF_8));
        out.flush();
        if (in.read() < 0) {
            peerGone.countDown();
        }
    };

    private void start() throws IOException {
        server.start(0, "127.0.0.1", null, List.of(), new HttpLimits(16, 1024, READ_TIMEOUT_MS, 1000),
                _ -> HttpResponse.streamedUntilClosed(200, Map.of("Content-Type", List.of("text/event-stream")), body));
    }

    private static String readUntilGreeting(InputStream in) throws IOException {
        final var text = new StringBuilder();
        while (text.indexOf(GREETING) < 0) {
            final var b = in.read();
            if (b < 0) {
                break;
            }
            text.append((char) b);
        }
        return text.toString();
    }

    @Test
    public void test_an_open_ended_body_outlives_the_read_deadline_and_ends_with_the_peer() throws Exception {
        start();
        try (var socket = new Socket("127.0.0.1", server.boundPort())) {
            socket.getOutputStream().write("GET /x HTTP/1.1\r\nHost: a\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            final var in = socket.getInputStream();
            final var head = readUntilGreeting(in);

            assertTrue(head.startsWith("HTTP/1.1 200"), head);
            assertTrue(head.contains("Connection: close"), head);
            assertFalse(head.contains("Content-Length"), head);
            Thread.sleep(READ_TIMEOUT_MS * 3);
            assertEquals(1, peerGone.getCount());

            socket.shutdownOutput();
            assertTrue(peerGone.await(10, TimeUnit.SECONDS));
            assertEquals(-1, in.read());
        }
    }

    @Test
    public void test_a_known_length_stream_keeps_its_content_length() throws IOException {
        final var known = new HttpBody() {
            @Override
            public long length() {
                return 3;
            }

            @Override
            public void writeTo(OutputStream out) throws IOException {
                out.write("abc".getBytes(StandardCharsets.US_ASCII));
            }
        };
        final var out = new ByteArrayOutputStream();
        HttpResponseWriter.write(out, HttpResponse.streamed(200, Map.of(), known), true);
        final var text = out.toString(StandardCharsets.US_ASCII);

        assertTrue(text.contains("Content-Length: 3\r\n"), text);
        assertTrue(text.endsWith("\r\n\r\nabc"), text);
    }

    @Test
    public void test_an_open_ended_body_written_directly_has_no_content_length() throws IOException {
        final var out = new ByteArrayOutputStream();
        HttpResponseWriter.write(out, HttpResponse.streamedUntilClosed(200, Map.of(), body), false);
        final var text = out.toString(StandardCharsets.US_ASCII);

        assertFalse(text.contains("Content-Length"), text);
        assertTrue(text.endsWith(GREETING), text);
        assertEquals(HttpBody.UNKNOWN_LENGTH, body.length());
    }
}
