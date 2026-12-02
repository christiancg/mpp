package org.ccg.mpp.unit.client.support;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

public final class FakeHttpListener implements Closeable {
    private final ServerSocket server;
    private final List<byte[]> received = new CopyOnWriteArrayList<>();
    private volatile byte[] reply = "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.UTF_8);

    public FakeHttpListener() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(this::acceptLoop);
    }

    public int port() {
        return server.getLocalPort();
    }

    public FakeHttpListener answer(String head, byte[] body) {
        final var bytes = new ByteArrayOutputStream();
        bytes.writeBytes(head.getBytes(StandardCharsets.ISO_8859_1));
        bytes.writeBytes(body);
        reply = bytes.toByteArray();
        return this;
    }

    public FakeHttpListener answer(String head, String body) {
        return answer(head, body.getBytes(StandardCharsets.UTF_8));
    }

    public List<byte[]> received() {
        return List.copyOf(received);
    }

    public String lastRequest() {
        return new String(received.getLast(), StandardCharsets.ISO_8859_1);
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                received.add(readRequest(socket.getInputStream()));
                socket.getOutputStream().write(reply);
                socket.getOutputStream().flush();
            } catch (IOException e) {
                if (server.isClosed()) {
                    return;
                }
            }
        }
    }

    private static byte[] readRequest(InputStream in) throws IOException {
        final var request = new ByteArrayOutputStream();
        var contentLength = 0;
        var line = new ByteArrayOutputStream();
        while (true) {
            final var next = in.read();
            if (next < 0) {
                return request.toByteArray();
            }
            request.write(next);
            if (next != '\n') {
                line.write(next);
                continue;
            }
            final var text = line.toString(StandardCharsets.ISO_8859_1).strip();
            line = new ByteArrayOutputStream();
            if (text.isEmpty()) {
                request.writeBytes(in.readNBytes(contentLength));
                return request.toByteArray();
            }
            if (text.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                contentLength = Integer.parseInt(text.substring(text.indexOf(':') + 1).strip());
            }
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}
